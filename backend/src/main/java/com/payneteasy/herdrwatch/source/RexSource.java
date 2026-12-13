package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.Registry;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.Health;
import com.payneteasy.herdrwatch.source.RexProtocol.AttachAllArgs;
import com.payneteasy.herdrwatch.source.RexProtocol.BlockCall;
import com.payneteasy.herdrwatch.source.RexProtocol.Hello;
import com.payneteasy.herdrwatch.source.RexProtocol.Incoming;
import com.payneteasy.herdrwatch.source.RexProtocol.ProgramStatus;
import com.payneteasy.herdrwatch.source.RexProtocol.ProcessResult;
import com.payneteasy.herdrwatch.source.RexProtocol.Request;
import com.payneteasy.herdrwatch.source.RexProtocol.ResumeRecord;
import com.payneteasy.herdrwatch.source.RexProtocol.ResumeRecords;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionArg;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionList;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionRef;
import com.payneteasy.herdrwatch.source.RexProtocol.SessionView;
import com.payneteasy.herdrwatch.source.RexProtocol.StatusRecord;
import com.payneteasy.herdrwatch.source.RexProtocol.TitleResult;
import com.payneteasy.herdrwatch.source.RexProtocol.WindowLabelArgs;
import com.payneteasy.herdrwatch.source.RexProtocol.WindowView;
import com.payneteasy.herdrwatch.source.RexSnapshotMapper.BlockData;
import com.payneteasy.herdrwatch.source.RexSnapshotMapper.SessionData;
import com.payneteasy.herdrwatch.source.RexWindowLabels.Change;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Источник состояния терминала <b>Rex</b> через его управляющий API — без запуска {@code rex}
 * (и вообще без процессов, кроме ssh для удалённого хоста).
 *
 * <p>Одно постоянное соединение на хост: WebSocket {@code /api/control} (подпротокол
 * {@code rex.control.v1}) на unix-сокете сервера Rex ({@link RexTransport}, {@link WebSocketClient}).
 * В отличие от herdr, Rex не закрывает соединение после ответа: запросы и события идут по одному
 * каналу, запросы — параллельно (ответ сопоставляется по {@code id}).
 *
 * <p>Та же схема «событие = триггер, снимок = истина», что у {@link SocketSource}: подписка
 * {@code session.attach_all(event_scope=all)}; значимое событие (статус программы, заголовок,
 * раскладка, сессии) лишь планирует пересъёмку с троттлом {@value #DEBOUNCE_MS} мс; плюс страховочный
 * снимок каждые {@code pollInterval} с. Снимок = {@code session.list} → {@code session.view} по сессиям
 * → {@code program_status} по терминалам → {@code title}/{@code process} у тех, где статус есть.
 *
 * <p>Единственная запись в Rex — по желанию ({@code rexStatusEmoji}): эмодзи статуса агента в начале
 * метки окна ({@link RexWindowLabels}), чтобы статус был виден в сайдбаре самого Rex. При остановке
 * источника метки возвращаются без эмодзи.
 */
public class RexSource implements Source {

    private static final Logger log = LoggerFactory.getLogger(RexSource.class);

    private static final long DEBOUNCE_MS = 200;
    private static final long CALL_TIMEOUT_S = 10;
    /** Метки окон — не повод держать снимок или остановку: ждём недолго и пачкой. */
    private static final long LABEL_TIMEOUT_S = 3;
    private static final int MAX_MESSAGE_BYTES = 16 * 1024 * 1024;

    /** События сессии, меняющие то, что мы показываем. */
    private static final Set<String> SESSION_EVENTS = Set.of(
            "window_created", "window_closed", "window_label_changed", "active_window_changed",
            "block_created", "block_closed", "session_label_changed", "session_view_changed");
    /** События терминала (имя может прийти с префиксом создателя — сравниваем по хвосту). */
    private static final List<String> BLOCK_EVENTS = List.of(
            "program_status_changed", "program_status_removed", "title_changed", "pwd_changed",
            "child_exited");
    private static final Set<String> SERVER_EVENTS = Set.of(
            "session_created", "session_destroyed", "session_moved", "event_dropped");

    private final HostDef cfg;
    private final Registry registry;
    private final AtomicLong reqId = new AtomicLong();
    private final Map<String, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();

    private volatile boolean running = true;
    private volatile Thread worker;
    private volatile RexTransport transport;
    private volatile WebSocketClient ws;
    private volatile boolean attached;
    private volatile ScheduledExecutorService scheduler;
    private ScheduledFuture<?> trigger;                   // под synchronized(this)
    private volatile Health reported;

    /** null — эмодзи в метках окон выключены. Доступ — под {@link #labelLock}. */
    private final RexWindowLabels labels;
    private final Object labelLock = new Object();
    private boolean labelsStopped;                        // под labelLock
    private volatile String lastLabelError;

    public RexSource(HostDef cfg, Registry registry) {
        this.cfg = cfg;
        this.registry = registry;
        this.labels = cfg.rexStatusEmoji() ? new RexWindowLabels() : null;
    }

    @Override
    public void stop() {
        // до running=false: ответы на запросы восстановления читает рабочий поток
        restoreLabels();
        running = false;
        Thread t = worker;
        if (t != null) t.interrupt();
        closeTransport();
        stopScheduler();
    }

    @Override
    public void run() {
        worker = Thread.currentThread();
        log.info("[{}] rex source starting — target={}, socket={}, poll-floor={}s, reconnect={}s",
                cfg.id(), target(), RexTransport.resolveSocketPath(cfg), cfg.pollInterval(), cfg.reconnectDelay());
        while (running) {
            try {
                connection();
            } catch (Exception e) {
                if (!running) break;
                Health h = classify(e);
                announce(h, "[" + cfg.id() + "] " + describe(h, e)
                        + " — retry in " + cfg.reconnectDelay() + "s. " + troubleshoot());
                registry.setHealth(cfg.id(), h);
            }
            if (!running) break;
            sleepSeconds(cfg.reconnectDelay());
        }
        log.info("[{}] rex source stopped", cfg.id());
    }

    /** Одно соединение: handshake → hello/welcome → attach + снимки → чтение до обрыва. */
    private void connection() throws IOException {
        try (RexTransport t = RexTransport.open(cfg)) {
            transport = t;
            WebSocketClient c = WebSocketClient.connect(t.in(), t.out(), "localhost", "/api/control",
                    RexProtocol.SUBPROTOCOL, MAX_MESSAGE_BYTES);
            ws = c;
            c.sendText(RexProtocol.MAPPER.writeValueAsString(Hello.of("1")));
            String first = c.readText();
            if (first == null) throw new EOFException("Rex closed the connection before welcome");
            Incoming welcome = RexProtocol.MAPPER.readValue(first, Incoming.class);
            if (!"welcome".equals(welcome.type()) || !RexProtocol.SUBPROTOCOL.equals(welcome.protocol())) {
                throw new IOException("unexpected first message from Rex: " + welcome.type());
            }

            startScheduler();
            while (running) {
                String text = c.readText();
                if (text == null) throw new EOFException("Rex closed the control connection");
                dispatch(text);
            }
        } finally {
            attached = false;
            stopScheduler();
            ws = null;
            transport = null;
            failPending(new IOException("Rex connection closed"));
        }
    }

    private void dispatch(String text) {
        Incoming m;
        try {
            m = RexProtocol.MAPPER.readValue(text, Incoming.class);
        } catch (IOException e) {
            log.debug("[{}] bad message from Rex: {}", cfg.id(), e.toString());
            return;
        }
        if ("response".equals(m.type())) {
            CompletableFuture<JsonNode> f = m.id() != null ? pending.remove(m.id()) : null;
            if (f == null) return;
            if (m.error() != null) {
                f.completeExceptionally(new RexCallException(m.error().code(), m.error().message()));
            } else {
                f.complete(m.payload() != null ? m.payload() : NullNode.getInstance());
            }
        } else if ("event".equals(m.type())) {
            if (relevant(m.payload())) triggerSnapshotThrottled();
        }
        // прочие типы протокол велит пропускать
    }

    static boolean relevant(JsonNode ev) {
        if (ev == null) return false;
        String type = ev.path("type").asText("");
        if (SERVER_EVENTS.contains(type)) return true;
        if (!"session_event".equals(type)) return false;
        JsonNode inner = ev.path("payload").path("event");
        String innerType = inner.path("type").asText("");
        if (SESSION_EVENTS.contains(innerType)) return true;
        if (!"block_event".equals(innerType)) return false;
        String name = inner.path("payload").path("name").asText("");
        for (String n : BLOCK_EVENTS) if (name.equals(n) || name.endsWith("." + n)) return true;
        return false;
    }

    // --- планировщик: attach, seed, страховочный снимок, троттл ---

    private synchronized void startScheduler() {
        stopScheduler();
        ScheduledExecutorService s = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread th = new Thread(r, "rex-snap-" + cfg.id());
            th.setDaemon(true);
            return th;
        });
        scheduler = s;
        s.execute(this::attachAndSeed);
        long floor = cfg.pollInterval();
        s.scheduleWithFixedDelay(this::fetchSnapshotSafe, floor, floor, TimeUnit.SECONDS);
    }

    private synchronized void stopScheduler() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        trigger = null;
    }

    private synchronized void triggerSnapshotThrottled() {
        ScheduledExecutorService s = scheduler;
        if (s == null || s.isShutdown()) return;
        if (trigger != null && !trigger.isDone()) return;
        trigger = s.schedule(this::fetchSnapshotSafe, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

    private void attachAndSeed() {
        try {
            call("session.attach_all", new AttachAllArgs("all"), JsonNode.class);
            attached = true;
            log.info("[{}] attached to Rex events", cfg.id());
        } catch (Exception e) {
            if (!running) return;
            log.warn("[{}] session.attach_all failed ({}) — reconnecting", cfg.id(), e.toString());
            closeTransport();   // читатель получит EOF → переподключение
            return;
        }
        fetchSnapshotSafe();
    }

    private void fetchSnapshotSafe() {
        if (!running || !attached) return;
        try {
            fetchAndApply();
        } catch (Exception e) {
            if (!running) return;
            Health h = classify(e);
            announce(h, "[" + cfg.id() + "] Rex snapshot failed (" + e + ") — " + troubleshoot());
            registry.setHealth(cfg.id(), h);
            if (e instanceof TimeoutException || e.getCause() instanceof TimeoutException) {
                closeTransport();   // сервер молчит — соединение считаем мёртвым
            }
        }
    }

    /** Снимок всего сервера. Запросы одного уровня уходят пачкой и ждутся вместе. */
    private void fetchAndApply() throws Exception {
        SessionList list = call("session.list", Map.of(), SessionList.class);
        List<SessionRef> refs = list.sessions() != null ? list.sessions() : List.of();

        Map<SessionRef, CompletableFuture<JsonNode>> viewCalls = new LinkedHashMap<>();
        for (SessionRef r : refs) viewCalls.put(r, send("session.view", new SessionArg(r.sessionId())));

        // Кадр неполный, если вызов, от которого зависит список агентов, упал не потому, что
        // объект исчез (not_found), — тогда архив/восстановление считают Rex «неизвестным» (D12).
        AtomicBoolean gaps = new AtomicBoolean(list.sessions() == null);
        List<SessionView> views = new ArrayList<>();
        for (var e : viewCalls.entrySet()) {
            SessionView v = await(e.getValue(), SessionView.class, gaps);   // null — сессию уже закрыли
            if (v != null) views.add(v);
        }

        // program_status всех терминалов разом
        Map<String, CompletableFuture<JsonNode>> statusCalls = new LinkedHashMap<>();
        Map<String, String> sessionOf = new HashMap<>();
        for (SessionView v : views) {
            if (!RexSnapshotMapper.structurallyComplete(v)) gaps.set(true);   // нет списка — не «пусто»
            for (WindowView w : v.windows() != null ? v.windows() : List.<WindowView>of()) {
                for (var b : RexSnapshotMapper.blocksOf(w)) {
                    if (b.creatorName() != null && !RexProtocol.TERMINAL.equals(b.creatorName())) continue;
                    sessionOf.put(b.blockId(), v.sessionId());
                    statusCalls.put(b.blockId(), blockCall(v.sessionId(), b.blockId(), "program_status"));
                }
            }
        }
        Map<String, List<StatusRecord>> records = new HashMap<>();
        for (var e : statusCalls.entrySet()) {
            ProgramStatus ps = await(e.getValue(), ProgramStatus.class, gaps);
            if (ps != null && ps.records() == null) gaps.set(true);   // ответ без records — неизвестно
            if (ps != null && ps.records() != null && !ps.records().isEmpty()) records.put(e.getKey(), ps.records());
        }

        // заголовок и каталог — только у агентов. Каталог берём у процесса переднего плана
        // (process), а не из pwd: pwd сообщают только настроенные шеллы, агенты (Claude Code) — нет.
        Map<String, CompletableFuture<JsonNode>> titleCalls = new HashMap<>();
        Map<String, CompletableFuture<JsonNode>> processCalls = new HashMap<>();
        Map<String, CompletableFuture<JsonNode>> resumeCalls = new HashMap<>();
        for (String blockId : records.keySet()) {
            String sid = sessionOf.get(blockId);
            titleCalls.put(blockId, blockCall(sid, blockId, "title"));
            processCalls.put(blockId, blockCall(sid, blockId, "process"));
            // команда перезапуска — источник session id (кандидата) для записей сессий
            resumeCalls.put(blockId, blockCall(sid, blockId, "program_resume_records"));
        }
        Map<String, Map<String, BlockData>> blocksBySession = new HashMap<>();
        Map<String, String> titles = new HashMap<>();
        for (var e : records.entrySet()) {
            String blockId = e.getKey();
            TitleResult t = await(titleCalls.get(blockId), TitleResult.class);
            ProcessResult p = await(processCalls.get(blockId), ProcessResult.class);
            ResumeRecords rr = await(resumeCalls.get(blockId), ResumeRecords.class, gaps);
            if (rr != null && rr.records() == null) gaps.set(true);
            List<ResumeRecord> resume = (rr != null && rr.records() != null) ? rr.records() : List.of();
            String cwd = (p != null && p.foreground() != null) ? p.foreground().cwd() : null;
            String title = t != null ? t.title() : null;
            if (title != null) titles.put(blockId, title);
            blocksBySession.computeIfAbsent(sessionOf.get(blockId), k -> new HashMap<>())
                    .put(blockId, new BlockData(e.getValue(), title, cwd, resume));
        }

        List<SessionData> sessions = new ArrayList<>();
        int number = 0;
        for (SessionView v : views) {
            sessions.add(new SessionData(++number, v, blocksBySession.getOrDefault(v.sessionId(), Map.of())));
        }
        RexSnapshotMapper.Result r = RexSnapshotMapper.map(sessions, cfg.rexGrouping());
        announce(Health.CONNECTED, "[" + cfg.id() + "] connected to Rex at " + target()
                + " — " + r.workspaces().size() + " session(s), " + r.agents().size() + " agent(s)");
        registry.applyFrame(cfg, Instant.now().getEpochSecond(), r.workspaces(), r.agents(), true, !gaps.get());
        if (labels != null) syncLabels(views, records, titles);
    }

    // --- эмодзи статуса в метках окон ---

    private void syncLabels(List<SessionView> views, Map<String, List<StatusRecord>> records,
                            Map<String, String> titles) {
        List<RexWindowLabels.Window> windows = new ArrayList<>();
        for (SessionView v : views) {
            for (WindowView w : v.windows() != null ? v.windows() : List.<WindowView>of()) {
                if (w.windowId() == null) continue;
                List<RexWindowLabels.Agent> agents = new ArrayList<>();
                for (var b : RexSnapshotMapper.blocksOf(w)) {
                    StatusRecord rec = RexSnapshotMapper.primary(records.get(b.blockId()));
                    if (rec == null) continue;
                    agents.add(new RexWindowLabels.Agent(
                            RexSnapshotMapper.status(rec.state()),
                            RexSnapshotMapper.stripTitle(titles.get(b.blockId())),
                            b.blockId().equals(w.focusedBlockId())));
                }
                windows.add(new RexWindowLabels.Window(v.sessionId(), w.windowId(), w.label(), agents));
            }
        }
        synchronized (labelLock) {
            if (labelsStopped) return;
            writeLabels(labels.plan(windows));
        }
    }

    /** Остановка: вернуть нашим окнам метки без эмодзи и больше не писать. */
    private void restoreLabels() {
        if (labels == null) return;
        synchronized (labelLock) {
            if (labelsStopped) return;
            labelsStopped = true;
            List<Change> changes = labels.restore();
            if (changes.isEmpty() || ws == null) return;
            writeLabels(changes);
            log.info("[{}] restored {} Rex window label(s)", cfg.id(), changes.size());
        }
    }

    /** Запросы уходят пачкой; ждём их вместе не дольше {@value #LABEL_TIMEOUT_S} с. Под labelLock. */
    private void writeLabels(List<Change> changes) {
        if (changes.isEmpty()) return;
        Map<Change, CompletableFuture<JsonNode>> calls = new LinkedHashMap<>();
        for (Change c : changes) {
            calls.put(c, send("session.set_window_label",
                    new WindowLabelArgs(c.sessionId(), c.windowId(), c.label())));
        }
        try {
            CompletableFuture.allOf(calls.values().toArray(CompletableFuture[]::new))
                    .get(LABEL_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
            // разберём по одному ниже
        }
        for (var e : calls.entrySet()) {
            CompletableFuture<JsonNode> f = e.getValue();
            if (f.isDone() && !f.isCompletedExceptionally()) {
                labels.written(e.getKey());
                lastLabelError = null;
            } else {
                String err = f.isDone() ? f.exceptionNow().toString() : "timeout";
                if (!err.equals(lastLabelError)) {
                    log.warn("[{}] cannot set Rex window label ({}): {}", cfg.id(), e.getKey().windowId(), err);
                    lastLabelError = err;
                }
            }
        }
    }

    // --- запросы ---

    /** Подключён ли источник к Rex и подписан ли на события (можно звать {@link #rpc}). */
    public boolean isAttached() {
        return running && attached;
    }

    /** Конфигурация, с которой запущен источник. */
    public HostDef config() {
        return cfg;
    }

    /**
     * Разовый запрос к Rex по уже открытому соединению источника — для адаптера архива и
     * восстановления (одно соединение на хост). Ошибка Rex — {@link RexCallException} с кодом.
     */
    public JsonNode rpc(String method, Object payload) throws IOException {
        if (!isAttached()) throw new IOException("not connected to Rex on " + cfg.id());
        try {
            return get(send(method, payload));
        } catch (IOException e) {
            throw e;
        } catch (TimeoutException e) {
            throw new IOException("Rex did not answer " + method + " in " + CALL_TIMEOUT_S + " s", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } catch (Exception e) {
            throw new IOException(e.toString(), e);
        }
    }

    private CompletableFuture<JsonNode> blockCall(String sessionId, String blockId, String method) {
        return send(RexProtocol.TERMINAL + "." + method, new BlockCall(sessionId, blockId, Map.of()));
    }

    /** Отправить запрос; ответ придёт в {@link #dispatch} читающим потоком. */
    private CompletableFuture<JsonNode> send(String method, Object payload) {
        String id = "hw-" + reqId.incrementAndGet();
        CompletableFuture<JsonNode> f = new CompletableFuture<>();
        WebSocketClient c = ws;
        if (c == null) {
            f.completeExceptionally(new IOException("not connected to Rex"));
            return f;
        }
        pending.put(id, f);
        try {
            c.sendText(RexProtocol.MAPPER.writeValueAsString(Request.of(id, method, payload)));
        } catch (IOException e) {
            pending.remove(id);
            f.completeExceptionally(e);
        }
        return f;
    }

    /** Запрос, без которого снимка нет: любая ошибка — исключение. */
    private <T> T call(String method, Object payload, Class<T> type) throws Exception {
        JsonNode node = get(send(method, payload));
        return RexProtocol.MAPPER.treeToValue(node, type);
    }

    /**
     * Ответ про отдельную сессию/блок: если объект исчез между запросами (not_found и т.п.) —
     * null, а не провал всего снимка. Обрыв соединения и таймаут пробрасываются.
     */
    /** Как {@link #await(CompletableFuture, Class)}, но отказ не из-за исчезновения объекта — пробел в кадре. */
    private <T> T await(CompletableFuture<JsonNode> f, Class<T> type, AtomicBoolean gaps) throws Exception {
        try {
            JsonNode n = get(f);
            T v = (n == null || n.isNull()) ? null : RexProtocol.MAPPER.treeToValue(n, type);
            if (v == null) gaps.set(true);   // пустой ответ — неизвестно, а не «объекта нет»
            return v;
        } catch (RexCallException e) {
            log.debug("[{}] Rex call failed: {}", cfg.id(), e.getMessage());
            if (!"not_found".equals(e.code)) gaps.set(true);
            return null;
        }
    }

    private <T> T await(CompletableFuture<JsonNode> f, Class<T> type) throws Exception {
        try {
            return RexProtocol.MAPPER.treeToValue(get(f), type);
        } catch (RexCallException e) {
            log.debug("[{}] Rex call failed: {}", cfg.id(), e.getMessage());
            return null;
        }
    }

    private static JsonNode get(CompletableFuture<JsonNode> f) throws Exception {
        try {
            return f.get(CALL_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception ex) throw ex;
            throw e;
        }
    }

    private void failPending(Exception cause) {
        for (var it = pending.entrySet().iterator(); it.hasNext(); ) {
            it.next().getValue().completeExceptionally(cause);
            it.remove();
        }
    }

    private void closeTransport() {
        WebSocketClient c = ws;
        if (c != null) c.close();
        RexTransport t = transport;
        if (t != null) try { t.close(); } catch (IOException ignored) { }
    }

    /** Ошибка, которую вернул сам Rex на запрос (code — как в протоколе: not_found, conflict…). */
    public static final class RexCallException extends IOException {
        final String code;

        public String code() {
            return code;
        }

        RexCallException(String code, String message) {
            super(code + ": " + message);
            this.code = code;
        }
    }

    // --- health / логи ---

    /** local + «сокета нет / refused» (Rex не запущен, машина в порядке) → DEGRADED; иначе UNREACHABLE. */
    private Health classify(Exception e) {
        if (cfg.local()) {
            if (e instanceof NoSuchFileException || e instanceof ConnectException) return Health.DEGRADED;
            String m = String.valueOf(e.getMessage()).toLowerCase();
            if (m.contains("refused") || m.contains("no such file")) return Health.DEGRADED;
        }
        return Health.UNREACHABLE;
    }

    private String describe(Health h, Exception e) {
        return (h == Health.DEGRADED ? "Rex server socket unavailable at " : "cannot reach Rex at ")
                + target() + " (" + e + ")";
    }

    private String target() {
        return cfg.local() ? "local" : "ssh:" + cfg.host();
    }

    private String troubleshoot() {
        if (cfg.local()) {
            return "check: Rex running (rex whoami), socket at " + RexTransport.resolveSocketPath(cfg);
        }
        return "check: passwordless SSH to " + cfg.host() + ", socat on remote, Rex server socket at "
                + RexTransport.resolveSocketPath(cfg);
    }

    private void announce(Health h, String msg) {
        if (reported == h) return;
        reported = h;
        if (h == Health.CONNECTED) log.info(msg); else log.warn(msg);
    }

    private void sleepSeconds(int s) {
        try {
            Thread.sleep(s * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
