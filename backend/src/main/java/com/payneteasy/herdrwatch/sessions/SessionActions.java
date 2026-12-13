package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.HostStore;
import com.payneteasy.herdrwatch.Registry;
import com.payneteasy.herdrwatch.adapters.AgentBackend;
import com.payneteasy.herdrwatch.adapters.AgentBackend.CloseRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.LiveAgent;
import com.payneteasy.herdrwatch.adapters.AgentBackend.OpenRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackends;
import com.payneteasy.herdrwatch.adapters.BackendException;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.HostState;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import com.payneteasy.herdrwatch.source.HerdrControl;
import com.payneteasy.herdrwatch.source.MachineFiles;

import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Архив и восстановление разговора (design D5, D6, D10; tasks 4.2, 4.4).
 *
 * <p>Порядок архива: проверки → флаги текущего процесса → копия транскрипта → запись ARCHIVING со
 * всем, что нужно для восстановления → закрытие по контракту → ARCHIVED. Порядок восстановления:
 * проверки по всем хостам хранилища и свежий запрос к целевому → команда, каталог, транскрипт →
 * RESTORING → открыть → ждать подтверждённый session id → ACTIVE или FAILED. «Неизвестно» нигде не
 * читается как «нет» (D12), {@code force} снимает только проверку статуса агента.
 */
@ApplicationScoped
public class SessionActions {

    private static final Logger log = LoggerFactory.getLogger(SessionActions.class);

    /** Отказ действия: HTTP-код и текст для пользователя. */
    public static final class ActionError extends Exception {
        private final int status;

        public ActionError(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    /** Командная строка процесса панели (в тестах — подмена). */
    interface ArgvFetcher {
        List<List<String>> foregroundArgv(HostDef host, String paneId) throws IOException;
    }

    /** Проверка каталога на машине (в тестах — подмена). */
    interface DirCheck {
        boolean isDirectory(HostDef host, String path) throws IOException;
    }

    @Inject SessionRecordStore records;
    @Inject SessionRecorder recorder;
    @Inject TranscriptBackups transcripts;
    @Inject SessionsConfig config;
    @Inject HostStore hostStore;
    @Inject Registry registry;
    @Inject AgentBackends agentBackends;

    Function<String, Optional<HostDef>> hostById;
    Supplier<List<HostDef>> allHosts;
    Function<String, HostState> stateOf;
    Function<HostDef, AgentBackend> backendFor;
    Supplier<Long> clock = () -> Instant.now().getEpochSecond();
    ArgvFetcher argvFetcher = HerdrControl::foregroundArgv;
    DirCheck dirCheck = MachineFiles::isDirectory;
    Map<String, String> resumeTemplates;
    boolean backupByDefault = true;
    Duration restoreTimeout = Duration.ofSeconds(60);
    long pollMillis = 500;

    private final Map<SessionKey, ReentrantLock> locks = new ConcurrentHashMap<>();

    @PostConstruct
    void init() {
        hostById = hostStore::get;
        allHosts = hostStore::all;
        stateOf = registry::get;
        backendFor = agentBackends::forHost;
        resumeTemplates = config.resume();
        backupByDefault = config.transcriptBackup();
        restoreTimeout = config.restoreTimeout();
    }

    /**
     * После рестарта запись, застрявшая в ARCHIVING/RESTORING, — FAILED: она восстановима, а если
     * агент на самом деле жив, регистратор по первому же кадру вернёт её в ACTIVE (D10).
     */
    void onStart(@Observes StartupEvent ev) {
        recoverInterrupted();
    }

    void recoverInterrupted() {
        for (SessionRecord r : records.all()) {
            if (r.state() == State.ARCHIVING || r.state() == State.RESTORING) {
                String what = r.state() == State.ARCHIVING ? "archive" : "restore";
                records.update(r.id(), x -> x.toBuilder().state(State.FAILED)
                        .lastError(what + " was interrupted by a restart — check whether the terminal is still open")
                        .build());
                log.warn("session {} left in {} by a restart → FAILED", r.id(), r.state());
            }
        }
    }

    // --- архив ---

    public SessionRecord archive(String id, boolean force, Boolean backupOverride) throws ActionError {
        SessionRecord r = existing(id);
        ReentrantLock lock = lockOf(r.key());
        try {
            r = existing(id);
            if (r.state() != State.ACTIVE) {
                throw new ActionError(409, "only active sessions can be archived (this one is " + r.state() + ")");
            }
            requireUsableCwd(r);   // без каталога нечего восстанавливать — не закрываем (и не копируем вслепую)
            Placement p = singleConfirmedPlacement(r);
            HostDef def = usableHost(p.hostId());
            AgentBackend backend = backendFor.apply(def);
            if (!backend.canAct()) throw notImplemented(backend);
            String status = p.status() == null ? "unknown" : p.status();
            if (!force && !status.equals("idle") && !status.equals("done")) {
                throw new ActionError(409, "the agent is " + status + " — archive it when it is idle or done");
            }

            // флаги текущего процесса: сессию могли перезапустить с другими (D5 шаг 2)
            List<String> args = captureArgs(def, p, r);

            // копия транскрипта: неудача отменяет архив, ничего не закрыто (шаг 3)
            String backup = r.transcriptBackup();
            boolean wantBackup = backupOverride != null ? backupOverride : backupByDefault;
            if (wantBackup) {
                if (TranscriptBackups.supports(r)) {
                    try {
                        backup = transcripts.take(def, r);
                    } catch (IOException e) {
                        throw new ActionError(503, "transcript backup failed: " + e.getMessage());
                    }
                } else if (Boolean.TRUE.equals(backupOverride)) {
                    throw new ActionError(422, "transcript backup is supported for Claude Code sessions only");
                }
            }

            // всё нужное для восстановления — на диске до закрытия (шаг 4)
            String finalBackup = backup;
            records.update(id, x -> x.toBuilder().state(State.ARCHIVING).launchArgs(args)
                    .transcriptBackup(finalBackup).lastError(null).build());

            // закрыть по контракту (шаг 5)
            try {
                backend.closeSession(def, new CloseRequest(r.agentKind(), r.sessionRefKind(), r.agentSessionId(),
                        p.paneId(), force));
            } catch (BackendException e) {
                records.update(id, x -> x.toBuilder().state(State.ACTIVE).lastError(e.getMessage()).build());
                throw new ActionError(e.httpStatus(), e.getMessage());
            }
            recorder.dropPlacement(def.id(), r.key(), p.paneId());

            // шаг 6: другой живой экземпляр разговора — запись остаётся активной (D1)
            boolean stillOpen = !recorder.placements(r.key()).isEmpty();
            long now = clock.get();
            return records.update(id, x -> stillOpen
                    ? x.toBuilder().state(State.ACTIVE).build()
                    : x.toBuilder().state(State.ARCHIVED).archivedAt(now).build()).orElseThrow();
        } finally {
            lock.unlock();
        }
    }

    private List<String> captureArgs(HostDef def, Placement p, SessionRecord r) throws ActionError {
        List<String> argv;
        try {
            argv = LaunchArgsCapture.pick(r.agentKind(), argvFetcher.foregroundArgv(def, p.paneId()));
        } catch (IOException e) {
            throw new ActionError(503, "could not read the agent's command line: " + e.getMessage());
        }
        if (argv == null) throw new ActionError(409, "launch arguments unknown: no " + r.agentKind() + " process in the pane");
        List<String> args = LaunchArgs.fromArgv(r.agentKind(), argv);
        if (LaunchArgs.anyControlChars(args)) {
            throw new ActionError(409, "launch arguments contain control characters — edit them first");
        }
        return args;
    }

    // --- восстановление ---

    /**
     * Проверки и запуск — синхронно (ошибки сразу кодом), ожидание агента — в фоне: запись
     * возвращается в RESTORING и сама станет ACTIVE или FAILED.
     */
    public SessionRecord startRestore(String id, String targetHostId) throws ActionError {
        SessionRecord r = existing(id);
        SessionKey key = r.key();
        ReentrantLock lock = lockOf(key);
        HostDef target;
        try {
            r = existing(id);
            if (r.state() != State.ARCHIVED && r.state() != State.FAILED) {
                throw new ActionError(409, "only archived or failed sessions can be restored (this one is " + r.state() + ")");
            }
            requireUsableCwd(r);
            String hostId = targetHostId != null && !targetHostId.isBlank() ? targetHostId.trim()
                    : (r.lastPlacement() != null ? r.lastPlacement().hostId() : null);
            if (hostId == null) throw new ActionError(422, "choose a host to restore on");
            target = hostById.apply(hostId).orElseThrow(() -> new ActionError(422, "no host " + hostId));
            if (!target.enabled()) throw new ActionError(409, "host " + target.id() + " is disabled");
            if (!target.effectiveSessionStore().equals(r.sessionStore())) {
                throw new ActionError(409, "host " + target.id() + " is in session store " + target.effectiveSessionStore()
                        + ", the session lives in " + r.sessionStore());
            }
            AgentBackend backend = backendFor.apply(target);
            if (!backend.canAct()) throw notImplemented(backend);

            checkNotRunningAnywhere(r);
            checkNotRunningOn(backend, target, r);

            List<String> argv;
            try {
                argv = ResumeCommands.resolve(r, resumeTemplates);
            } catch (ResumeCommands.Unresolvable e) {
                throw new ActionError(422, e.getMessage());
            }
            try {
                if (!dirCheck.isDirectory(target, r.cwd())) {
                    throw new ActionError(422, "directory " + r.cwd() + " does not exist on " + target.id());
                }
            } catch (IOException e) {
                throw new ActionError(503, "could not check the directory on " + target.id() + ": " + e.getMessage());
            }
            try {
                transcripts.ensurePresent(target, r);
            } catch (TranscriptBackups.Missing e) {
                throw new ActionError(422, e.getMessage());
            } catch (IOException e) {
                throw new ActionError(503, "could not put the transcript back: " + e.getMessage());
            }

            records.update(id, x -> x.toBuilder().state(State.RESTORING).lastError(null).build());
            try {
                backend.openSession(target, new OpenRequest(r.cwd(), label(r), argv));
            } catch (BackendException e) {
                records.update(id, x -> x.toBuilder().state(State.FAILED).lastError(e.getMessage()).build());
                throw new ActionError(e.httpStatus(), e.getMessage());
            }
        } finally {
            lock.unlock();
        }
        String targetId = target.id();
        Thread.ofVirtual().name("restore-" + id).start(() -> awaitRestored(id, key, targetId));
        return existing(id);
    }

    /** Ждать, пока на целевом хосте не появится подтверждённый тот же разговор (D6 шаг 5). */
    void awaitRestored(String id, SessionKey key, String targetId) {
        long deadline = System.currentTimeMillis() + restoreTimeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            boolean up = recorder.placements(key).stream()
                    .anyMatch(p -> p.confirmed() && targetId.equals(p.hostId()));
            if (up) {
                long now = clock.get();
                records.update(id, x -> x.state() != State.RESTORING ? null
                        : x.toBuilder().state(State.ACTIVE).restoredAt(now).lastError(null).build());
                return;
            }
            try {
                Thread.sleep(pollMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        records.update(id, x -> x.state() != State.RESTORING ? null : x.toBuilder().state(State.FAILED)
                .lastError("the agent did not report session " + key.agentSessionId() + " within "
                        + restoreTimeout.toSeconds() + " s")
                .build());
    }

    /**
     * Все включённые хосты хранилища: привязка подтверждена, кадр свежий и полный, разговор нигде не
     * открыт, и нет живого агента того же вида без ссылки — он мог бы оказаться этим разговором.
     */
    private void checkNotRunningAnywhere(SessionRecord r) throws ActionError {
        long now = clock.get();
        for (HostDef h : allHosts.get()) {
            if (!h.enabled() || !h.effectiveSessionStore().equals(r.sessionStore())) continue;
            if (!h.sessionStoreConfirmed()) {
                throw new ActionError(409, "host " + h.id() + " was re-pointed — confirm its session store first");
            }
            HostState st = stateOf.apply(h.id());
            if (!HostFreshness.fresh(h, st, now)) {
                throw new ActionError(503, "state of host " + h.id() + " is unknown (not connected, incomplete or stale)");
            }
            for (AgentInfo a : st.agents()) {
                SessionRef ref = a.session();
                if (ref != null && sameConversation(r, ref)) {
                    throw new ActionError(409, "the session is already running on " + h.id() + " (" + a.paneId() + ")");
                }
                if (ref == null && r.agentKind().equals(SessionRefs.canonicalKind(a.kind()))) {
                    throw new ActionError(409, h.id() + " " + a.paneId() + " runs " + r.agentKind()
                            + " without a session id — cannot tell whether it is this session");
                }
            }
        }
        if (!recorder.placements(r.key()).isEmpty()) throw new ActionError(409, "the session is already running");
    }

    /** Свежий запрос к целевому рантайму, а не кэш кадра (D6 шаг 2). */
    private void checkNotRunningOn(AgentBackend backend, HostDef target, SessionRecord r) throws ActionError {
        List<LiveAgent> live;
        try {
            live = backend.listAgents(target);
        } catch (BackendException e) {
            throw new ActionError(e.httpStatus(), e.getMessage());
        }
        for (LiveAgent a : live) {
            if (a.session() != null && sameConversation(r, a.session())) {
                throw new ActionError(409, "the session is already running on " + target.id() + " (" + a.paneId() + ")");
            }
            if (a.session() == null && r.agentKind().equals(a.kind())) {
                throw new ActionError(409, target.id() + " " + a.paneId() + " runs " + r.agentKind()
                        + " without a session id — cannot tell whether it is this session");
            }
        }
    }

    private static boolean sameConversation(SessionRecord r, SessionRef ref) {
        return r.agentKind().equals(ref.agent()) && r.sessionRefKind().equals(ref.kind())
                && r.agentSessionId().equals(ref.id());
    }

    // --- предпросмотр ---

    public String preview(String id, int lines) throws ActionError {
        SessionRecord r = existing(id);
        Placement p = singleConfirmedPlacement(r);
        HostDef def = hostById.apply(p.hostId()).orElseThrow(() -> new ActionError(409, "host " + p.hostId() + " is gone"));
        AgentBackend backend = backendFor.apply(def);
        if (!backend.canAct()) throw notImplemented(backend);
        try {
            return backend.preview(def, p.paneId(), lines);
        } catch (BackendException e) {
            throw new ActionError(e.httpStatus(), e.getMessage());
        }
    }

    // --- общее ---

    private SessionRecord existing(String id) throws ActionError {
        return records.get(id).orElseThrow(() -> new ActionError(404, "no session with this id"));
    }

    /** Одно действие на разговор (D10): второе — сразу 409, а не ожидание. */
    private ReentrantLock lockOf(SessionKey key) throws ActionError {
        ReentrantLock lock = locks.computeIfAbsent(key, k -> new ReentrantLock());
        if (!lock.tryLock()) throw new ActionError(409, "another archive or restore of this session is in progress");
        return lock;
    }

    private Placement singleConfirmedPlacement(SessionRecord r) throws ActionError {
        List<Placement> all = recorder.placements(r.key());
        List<Placement> confirmed = all.stream().filter(Placement::confirmed).toList();
        if (confirmed.isEmpty()) {
            throw new ActionError(409, all.isEmpty() ? "the session is not open anywhere"
                    : "the session id is not confirmed by its runtime — archive is not available there");
        }
        if (confirmed.size() > 1) {
            throw new ActionError(409, "the session is open in " + confirmed.size() + " places — close the extra ones first");
        }
        return confirmed.get(0);
    }

    /** Хост существует, его привязка к хранилищу подтверждена, состояние известно (D12, D13). */
    private HostDef usableHost(String hostId) throws ActionError {
        HostDef def = hostById.apply(hostId).orElseThrow(() -> new ActionError(409, "host " + hostId + " is gone"));
        if (!def.sessionStoreConfirmed()) {
            throw new ActionError(409, "host " + hostId + " was re-pointed — confirm its session store first");
        }
        if (!HostFreshness.fresh(def, stateOf.apply(hostId), clock.get())) {
            throw new ActionError(503, "state of host " + hostId + " is unknown (not connected, incomplete or stale)");
        }
        return def;
    }

    /** Каталог разговора известен и годится для набора в терминал (D11). */
    private static void requireUsableCwd(SessionRecord r) throws ActionError {
        // управляющие символы — раньше «пусто»: "\t" isBlank, но это не неизвестный каталог, а опасный
        if (LaunchArgs.hasControlChars(r.cwd())) {
            throw new ActionError(422, "the session's directory contains control characters");
        }
        if (r.cwd() == null || r.cwd().isBlank()) {
            throw new ActionError(409, "the session's directory is unknown — it could not be restored");
        }
    }

    private static ActionError notImplemented(AgentBackend backend) {
        return new ActionError(501, backend.name() + " cannot archive or restore sessions yet");
    }

    static String label(SessionRecord r) {
        if (r.workspaceLabel() != null && !r.workspaceLabel().isBlank()) return r.workspaceLabel();
        String cwd = r.cwd() == null ? "" : r.cwd().replaceAll("/+$", "");
        int slash = cwd.lastIndexOf('/');
        return slash >= 0 ? cwd.substring(slash + 1) : cwd;
    }
}
