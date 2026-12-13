package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.FrameApplied;
import com.payneteasy.herdrwatch.HostStore;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.HostState;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.model.Model.WorktreeInfo;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ведёт записи сессий по кадрам хостов (design D1): одна запись на разговор в хранилище сессий,
 * сколько бы хостов его ни видели, плюс живые размещения — где разговор открыт сейчас.
 *
 * <p>Хост с неподтверждённой привязкой к хранилищу (перенастроили, D13) в записи не пишет: он мог
 * начать вести на другую машину, а записи легли бы в чужое хранилище. Монитор это не затрагивает.
 */
@ApplicationScoped
public class SessionRecorder {

    @Inject HostStore hosts;
    @Inject SessionRecordStore records;
    @Inject LaunchArgsCapture capture;

    private static final Logger log = LoggerFactory.getLogger(SessionRecorder.class);

    /** hostId → (разговор → его размещения на хосте, по одному на панель) по последнему кадру. */
    private final Map<String, Map<SessionKey, List<Placement>>> live = new ConcurrentHashMap<>();

    public SessionRecorder() {}

    SessionRecorder(HostStore hosts, SessionRecordStore records, LaunchArgsCapture capture) {
        this.hosts = hosts;
        this.records = records;
        this.capture = capture;
    }

    void onFrame(@Observes FrameApplied ev) {
        HostState now = ev.now();
        hosts.get(now.id()).ifPresent(current -> {
            try {
                accept(current, ev.source(), now, Instant.now().getEpochSecond());
            } catch (RuntimeException e) {
                // ошибка записей не должна ронять поток источника и монитор
                log.error("[{}] session records not updated: {}", now.id(), e.toString());
            }
        });
    }

    /**
     * Кадр принимается, только если источник запущен с текущей конфигурацией хоста: кадр,
     * задержавшийся после перенастройки, иначе лёг бы в записи под новой привязкой (D13).
     */
    void accept(HostDef current, HostDef source, HostState state, long now) {
        if (source != null && !source.equals(current)) return;
        apply(current, state, now);
    }

    /** Применить кадр хоста. Синхронно: размещения и записи меняются согласованно. */
    synchronized void apply(HostDef def, HostState state, long now) {
        if (!def.sessionStoreConfirmed()) {
            live.remove(def.id());
            return;
        }
        String store = def.effectiveSessionStore();
        String backend = backendOf(def);
        long frameTs = state.lastUpdate() != null ? state.lastUpdate() : now;
        Map<String, WorkspaceInfo> workspaces = new HashMap<>();
        for (WorkspaceInfo w : state.workspaces()) workspaces.put(w.id(), w);

        // все размещения разговора на хосте — разговор может быть открыт в нескольких панелях
        Map<SessionKey, List<Placement>> current = new LinkedHashMap<>();
        Map<Placement, AgentInfo> agentOf = new HashMap<>();   // данные панели — от того же агента
        for (AgentInfo a : state.agents()) {
            SessionRef ref = a.session();
            if (ref == null) continue;
            SessionKey key = new SessionKey(store, ref.agent(), ref.kind(), ref.id());
            Placement p = new Placement(def.id(), backend, a.paneId(), a.workspaceId(), a.tabId(),
                    normStatus(a.status()), ref.confirmed(), a.title());
            current.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
            agentOf.put(p, a);
        }
        Map<SessionKey, List<Placement>> before = live.put(def.id(), current);
        if (before == null) before = Map.of();

        for (var e : current.entrySet()) {
            SessionKey key = e.getKey();
            // размещение и его агент выбираются вместе: cwd, метка и ветка записи описывают ту же
            // панель, что lastPlacement и захват флагов
            Placement best = bestOf(e.getValue());
            AgentInfo a = agentOf.get(best);
            Set<String> wasWorking = new HashSet<>();
            for (Placement q : before.getOrDefault(key, List.of())) {
                if ("working".equals(q.status())) wasWorking.add(q.paneId());
            }
            boolean intoWorking = e.getValue().stream()
                    .anyMatch(p -> "working".equals(p.status()) && !wasWorking.contains(p.paneId()));
            WorkspaceInfo w = workspaces.get(a.workspaceId());
            WorktreeInfo wt = worktreeOf(w, a.workspaceId());
            String aggregate = aggregateStatus(key);

            SessionRecord rec = records.compute(key, old -> {
                if (old == null) {
                    return new SessionRecord.Builder()
                            .id(UUID.randomUUID().toString())
                            .key(key)
                            .refConfidence(best.confirmed() ? SessionRef.CONFIRMED : SessionRef.CANDIDATE)
                            .cwd(a.cwd())
                            .workspaceLabel(w != null ? w.label() : null)
                            .branch(wt != null ? wt.branch() : null)
                            .worktree(wt != null && wt.linked())
                            .lastPlacement(best)
                            .state(State.ACTIVE)
                            .lastStatus(aggregate)
                            .firstSeenAt(now)
                            .lastActivityAt(now)
                            .build();
                }
                SessionRecord.Builder b = old.toBuilder().lastStatus(aggregate);
                if (best.confirmed()) b.refConfidence(SessionRef.CONFIRMED);
                // данные записи — только от размещения, которое становится lastPlacement: иначе
                // кандидат Rex перезаписал бы cwd подтверждённой панели herdr на другом хосте
                if (preferPlacement(old.lastPlacement(), best)) {
                    b.lastPlacement(best);
                    if (a.cwd() != null) b.cwd(a.cwd());
                    if (w != null && w.label() != null) b.workspaceLabel(w.label());
                    if (wt != null) b.branch(wt.branch()).worktree(wt.linked());
                }
                if (intoWorking) b.lastActivityAt(now);
                // заархивированный разговор снова открыт (вручную) — он активен; но кадр, снятый до
                // закрытия при архиве (ts не позже archivedAt), об этом не говорит
                if ((old.state() == State.ARCHIVED || old.state() == State.FAILED)
                        && (old.archivedAt() == null || frameTs > old.archivedAt())) {
                    b.state(State.ACTIVE);
                }
                return b.build();
            });

            if (rec.launchArgs() == null && best.confirmed() && "HERDR_TUI".equals(backend) && capture != null) {
                capture.request(def, best.paneId(), rec.id(), key);
            }
        }
    }

    /** Живые размещения разговора на всех хостах. */
    public List<Placement> placements(SessionKey key) {
        List<Placement> out = new ArrayList<>();
        for (Map<SessionKey, List<Placement>> m : live.values()) {
            List<Placement> l = m.get(key);
            if (l != null) out.addAll(l);
        }
        return out;
    }

    /** Разговор всё ещё открыт в этой панели этого хоста с подтверждённым id (по последнему кадру). */
    public boolean isLive(SessionKey key, String hostId, String paneId) {
        Map<SessionKey, List<Placement>> m = live.get(hostId);
        if (m == null) return false;
        for (Placement p : m.getOrDefault(key, List.of())) {
            if (p.confirmed() && paneId != null && paneId.equals(p.paneId())) return true;
        }
        return false;
    }

    /** Панель закрыта при архиве: её размещение больше не живое (не ждём следующего кадра). */
    public synchronized void dropPlacement(String hostId, SessionKey key, String paneId) {
        Map<SessionKey, List<Placement>> m = live.get(hostId);
        if (m == null) return;
        List<Placement> l = m.get(key);
        if (l == null) return;
        List<Placement> rest = l.stream().filter(p -> !p.paneId().equals(paneId)).toList();
        Map<SessionKey, List<Placement>> copy = new LinkedHashMap<>(m);
        if (rest.isEmpty()) copy.remove(key); else copy.put(key, rest);
        live.put(hostId, copy);
    }

    /** Хост удалён или выключен — его размещения больше не живые. */
    public void forgetHost(String hostId) {
        live.remove(hostId);
    }

    private static Placement bestOf(List<Placement> list) {
        Placement best = null;
        for (Placement p : list) {
            if (best == null || (p.confirmed() && !best.confirmed())
                    || (p.confirmed() == best.confirmed() && priority(p.status()) > priority(best.status()))) {
                best = p;
            }
        }
        return best;
    }

    static String backendOf(HostDef def) {
        return switch (def.dataSource()) {
            case REX -> "REX";
            case HERDR_CORE -> "HERDR_CORE";
            default -> "HERDR_TUI";
        };
    }

    private String aggregateStatus(SessionKey key) {
        String best = null;
        for (Placement p : placements(key)) {
            if (priority(p.status()) > priority(best)) best = p.status();
        }
        return best;
    }

    /** Последнее размещение: подтверждённое важнее кандидата, иначе — свежее. */
    private static boolean preferPlacement(Placement old, Placement p) {
        if (old == null || p.confirmed()) return true;
        return !old.confirmed() || old.hostId().equals(p.hostId());
    }

    private static WorktreeInfo worktreeOf(WorkspaceInfo w, String workspaceId) {
        if (w == null || w.worktrees() == null) return null;
        for (WorktreeInfo t : w.worktrees()) {
            if (workspaceId != null && workspaceId.equals(t.openWorkspaceId())) return t;
        }
        return null;
    }

    private static String normStatus(String s) {
        return s == null ? "unknown" : s.toLowerCase();
    }

    /** Как в frontend theme.ts: blocked > working > done > idle > unknown. */
    static int priority(String status) {
        if (status == null) return 0;
        return switch (status) {
            case "blocked" -> 5;
            case "working" -> 4;
            case "done" -> 3;
            case "idle" -> 2;
            default -> 1;
        };
    }
}
