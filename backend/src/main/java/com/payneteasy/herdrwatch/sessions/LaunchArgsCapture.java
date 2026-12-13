package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.source.HerdrControl;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Снимает флаги запуска агента с командной строки процесса в его панели (design D2) — в фоне,
 * не чаще раза в {@link #RETRY_MS} на запись, пока не получится. Только чтение
 * ({@code pane.process_info}); пишет только в запись, у которой флаги ещё не сняты.
 */
@ApplicationScoped
public class LaunchArgsCapture {

    private static final Logger log = LoggerFactory.getLogger(LaunchArgsCapture.class);
    static final long RETRY_MS = 30_000;

    /** Источник командных строк процессов панели (в тестах — подмена). */
    interface Fetcher {
        List<List<String>> foregroundArgv(HostDef host, String paneId) throws IOException;
    }

    /** Разговор всё ещё открыт в той панели, откуда снимали флаги (в тестах — подмена). */
    interface LiveCheck {
        boolean isLive(SessionKey key, String hostId, String paneId);
    }

    @Inject SessionRecordStore records;
    @Inject SessionRecorder recorder;
    Fetcher fetcher = HerdrControl::foregroundArgv;
    LiveCheck liveCheck;

    private final Map<String, Long> lastTry = new ConcurrentHashMap<>();
    private final Set<String> inflight = ConcurrentHashMap.newKeySet();

    public LaunchArgsCapture() {}

    LaunchArgsCapture(SessionRecordStore records, Fetcher fetcher, LiveCheck liveCheck) {
        this.records = records;
        this.fetcher = fetcher;
        this.liveCheck = liveCheck;
    }

    private boolean stillLive(SessionKey key, String hostId, String paneId) {
        if (liveCheck != null) return liveCheck.isLive(key, hostId, paneId);
        return recorder != null && recorder.isLive(key, hostId, paneId);
    }

    /** Попробовать снять флаги для записи (асинхронно, с ограничением частоты). */
    public void request(HostDef host, String paneId, String recordId, SessionKey key) {
        if (paneId == null) return;
        long now = System.currentTimeMillis();
        Long t = lastTry.get(recordId);
        if (t != null && now - t < RETRY_MS) return;
        if (!inflight.add(recordId)) return;
        lastTry.put(recordId, now);
        Thread.ofVirtual().name("launch-args-" + host.id()).start(() -> {
            try {
                captureNow(host, paneId, recordId, key);
            } finally {
                inflight.remove(recordId);
            }
        });
    }

    /** Синхронно: один снимок. Ошибка — тихо (повтор позже), запись не трогается. */
    void captureNow(HostDef host, String paneId, String recordId, SessionKey key) {
        String agentKind = key.agentKind();
        List<String> argv;
        try {
            argv = pick(agentKind, fetcher.foregroundArgv(host, paneId));
        } catch (IOException | RuntimeException e) {
            log.debug("[{}] launch args of {} not captured: {}", host.id(), paneId, e.toString());
            return;
        }
        if (argv == null) return;   // агента в панели не видно — попробуем позже
        // пока ходили за процессом, в панели мог запуститься другой разговор: его флаги — не наши
        if (!stillLive(key, host.id(), paneId)) return;
        List<String> args = LaunchArgs.fromArgv(agentKind, argv);
        if (LaunchArgs.anyControlChars(args)) {
            records.update(recordId, r -> r.launchArgs() != null ? null : r.toBuilder()
                    .lastError("launch arguments contain control characters — edit them before restoring")
                    .build());
            return;
        }
        records.update(recordId, r -> r.launchArgs() != null ? null : r.toBuilder().launchArgs(args).build());
    }

    /** Процесс агента среди процессов переднего плана: {@code argv[0]} — программа этого вида. */
    public static List<String> pick(String agentKind, List<List<String>> procs) {
        if (procs == null) return null;
        for (List<String> argv : procs) {
            if (argv.isEmpty() || argv.get(0) == null) continue;
            String prog = SessionRefs.canonicalKind(SessionRefs.basename(argv.get(0)));
            if (prog != null && prog.equals(agentKind)) return argv;
        }
        return null;
    }
}
