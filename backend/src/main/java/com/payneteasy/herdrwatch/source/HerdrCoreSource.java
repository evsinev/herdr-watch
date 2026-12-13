package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.Registry;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.Health;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ConnectException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * herdr-core (движок herdr app): постоянное соединение с подпиской {@code events.subscribe} — после
 * неё оно несёт только уведомления, каждое из которых лишь запускает (с антидребезгом) снимок на
 * отдельном соединении; плюс страховочный опрос раз в {@code pollInterval}. Только API, без {@code hc}.
 */
public class HerdrCoreSource implements Source {

    private static final Logger log = LoggerFactory.getLogger(HerdrCoreSource.class);
    private static final long DEBOUNCE_MS = 200;

    private final HostDef cfg;
    private final Registry registry;
    private volatile boolean running = true;
    private volatile Thread worker;
    private volatile SocketDuplex sub;
    private volatile String home;
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> pending;
    private Health lastAnnounced;

    public HerdrCoreSource(HostDef cfg, Registry registry) {
        this.cfg = cfg;
        this.registry = registry;
    }

    @Override
    public void run() {
        worker = Thread.currentThread();
        log.info("[{}] herdr-core source starting — socket={}, poll-floor={}s", cfg.id(),
                SocketDuplex.resolveSocketPath(cfg), cfg.pollInterval());
        while (running) {
            try {
                subscribeLoop();
            } catch (Exception e) {
                if (!running) break;
                Health h = classify(e);
                announce(h, "[" + cfg.id() + "] herdr-core unavailable (" + e.getMessage() + ") — retry in "
                        + cfg.reconnectDelay() + "s");
                registry.setHealth(cfg.id(), h);
            } finally {
                stopScheduler();
            }
            if (!running) break;
            try {
                Thread.sleep(cfg.reconnectDelay() * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        log.info("[{}] herdr-core source stopped", cfg.id());
    }

    private void subscribeLoop() throws IOException {
        try (SocketDuplex s = SocketDuplex.open(cfg)) {
            sub = s;
            HerdrCoreClient.request(s, "events.subscribe", Map.of());   // снимок в ответе не нужен — берём свой
            home = HerdrCoreClient.home(cfg, HerdrCoreClient.rpc(cfg));
            startScheduler();
            while (running) {
                String line = s.readLine();
                if (line == null) throw new IOException("herdr-core closed the subscription");
                if (!line.isBlank()) triggerSnapshot();
            }
        } finally {
            sub = null;
        }
    }

    private synchronized void startScheduler() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "core-snap-" + cfg.id());
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::snapshotSafe, 0, Math.max(cfg.pollInterval(), 1), TimeUnit.SECONDS);
    }

    private synchronized void stopScheduler() {
        if (scheduler != null) scheduler.shutdownNow();
        scheduler = null;
        pending = null;
    }

    /** Уведомление — повод перечитать; пачка уведомлений даёт один снимок. */
    private synchronized void triggerSnapshot() {
        if (scheduler == null || (pending != null && !pending.isDone())) return;
        pending = scheduler.schedule(this::snapshotSafe, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

    private void snapshotSafe() {
        if (!running) return;
        try {
            HerdrCoreSnapshot.Result r = HerdrCoreSnapshot.fetch(HerdrCoreClient.rpc(cfg), home);
            announce(Health.CONNECTED, "[" + cfg.id() + "] connected to herdr-core — " + r.workspaces().size()
                    + " space(s), " + r.agents().size() + " agent(s)");
            registry.applyFrame(cfg, Instant.now().getEpochSecond(), r.workspaces(), r.agents(), true, r.complete());
        } catch (Exception e) {
            if (!running) return;
            Health h = classify(e);
            announce(h, "[" + cfg.id() + "] herdr-core snapshot failed (" + e.getMessage() + ")");
            registry.setHealth(cfg.id(), h);
        }
    }

    /** Локальный сокет отсутствует / отказ — herdr-core не запущен (машина в порядке) → DEGRADED. */
    private Health classify(Exception e) {
        if (cfg.local()) {
            if (e instanceof NoSuchFileException || e instanceof ConnectException) return Health.DEGRADED;
            String m = String.valueOf(e.getMessage()).toLowerCase();
            if (m.contains("refused") || m.contains("no such file")) return Health.DEGRADED;
        }
        return Health.UNREACHABLE;
    }

    private synchronized void announce(Health h, String msg) {
        if (h != lastAnnounced) {
            if (h == Health.CONNECTED) log.info(msg); else log.warn(msg);
            lastAnnounced = h;
        }
    }

    @Override
    public void stop() {
        running = false;
        SocketDuplex s = sub;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
        stopScheduler();
        Thread w = worker;
        if (w != null) w.interrupt();
    }

    /** Домашний каталог машины ядра (для адаптера; null до подключения). */
    public String home() {
        return home;
    }

    public HostDef config() {
        return cfg;
    }
}
