package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.sessions.LaunchArgs;
import com.payneteasy.herdrwatch.sessions.SessionRefs;
import com.payneteasy.herdrwatch.source.RexControl;
import com.payneteasy.herdrwatch.source.RexControl.LiveBlock;
import com.payneteasy.herdrwatch.source.RexSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Rex (task 3.4): через соединение источника хоста ({@link RexSource#rpc}), никогда не CLI {@code rex}.
 * Закрывается только блок агента (последний блок окна закрывает окно; сессия Rex остаётся).
 * Открывается новая сессия Rex с терминалом, запускающим команду напрямую ({@code command}) —
 * без shell-строки. Флаги запуска — из команды перезапуска, которую сообщил сам агент.
 */
public class RexBackend implements AgentBackend {

    /** Операции Rex (в тестах — подмена, в работе — {@link RexControl} по источнику хоста). */
    interface Ops {
        List<LiveBlock> agents(HostDef host) throws IOException;
        void closeBlock(HostDef host, String sessionId, String blockId) throws IOException;
        String[] openSession(HostDef host, String label, String cwd, List<String> argv) throws IOException;
        String screen(HostDef host, String sessionId, String blockId, int lines) throws IOException;
    }

    static final int MAX_LABEL = 120;

    private final Ops ops;

    /** Источник Rex хоста по id — тот, что держит соединение для монитора. */
    public RexBackend(Function<String, Optional<RexSource>> sources) {
        this(new Ops() {
            private RexControl.Rpc src(HostDef h) throws IOException {
                return verifiedSource(sources.apply(h.id()), h)::rpc;
            }
            @Override public List<LiveBlock> agents(HostDef h) throws IOException {
                return RexControl.agents(src(h), h.rexGrouping());
            }
            @Override public void closeBlock(HostDef h, String sid, String bid) throws IOException {
                RexControl.closeBlock(src(h), sid, bid);
            }
            @Override public String[] openSession(HostDef h, String label, String cwd, List<String> argv) throws IOException {
                return RexControl.openSession(src(h), label, cwd, argv);
            }
            @Override public String screen(HostDef h, String sid, String bid, int lines) throws IOException {
                return RexControl.screen(src(h), sid, bid, lines);
            }
        });
    }

    RexBackend(Ops ops) {
        this.ops = ops;
    }

    /**
     * Источник Rex хоста, запущенный с той же конфигурацией, по которой шли проверки: хост
     * перенастроили посреди действия — отказ, а не запуск в другом Rex (D13).
     */
    static RexSource verifiedSource(Optional<RexSource> found, HostDef host) throws IOException {
        RexSource s = found.orElseThrow(() -> new IOException("Rex source of " + host.id() + " is not running"));
        if (!host.equals(s.config())) {
            throw new IOException("host " + host.id() + " was re-configured during the action — retry");
        }
        if (!s.isAttached()) throw new IOException("not connected to Rex on " + host.id());
        return s;
    }

    @Override
    public String name() {
        return "REX";
    }

    private List<LiveBlock> blocks(HostDef host) throws BackendException {
        try {
            return ops.agents(host);
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "Rex on " + host.id() + " did not answer: " + e.getMessage(), e);
        }
    }

    /** Блок по короткому id; два блока с одним коротким id (совпал хвост uuid) — отказ, не догадка. */
    private static LiveBlock unique(List<LiveBlock> live, String paneId, String hostId) throws BackendException {
        List<LiveBlock> found = live.stream().filter(b -> b.paneId().equals(paneId)).toList();
        if (found.isEmpty()) throw new BackendException(Kind.CONFLICT, "no agent in Rex pane " + paneId + " on " + hostId);
        if (found.size() > 1) {
            throw new BackendException(Kind.CONFLICT, "Rex pane id " + paneId + " is ambiguous on " + hostId + " — refusing to act");
        }
        return found.get(0);
    }

    private LiveBlock block(HostDef host, String paneId) throws BackendException {
        return unique(blocks(host), paneId, host.id());
    }

    @Override
    public List<LiveAgent> listAgents(HostDef host) throws BackendException {
        List<LiveAgent> out = new ArrayList<>();
        for (LiveBlock b : blocks(host)) {
            out.add(new LiveAgent(b.paneId(), b.workspaceId(), b.tabId(), b.kind(), b.status(), null, b.ref()));
        }
        return out;
    }

    @Override
    public void closeSession(HostDef host, CloseRequest req) throws BackendException {
        List<LiveBlock> live = blocks(host);
        List<LiveAgent> agents = new ArrayList<>();
        for (LiveBlock b : live) agents.add(new LiveAgent(b.paneId(), b.workspaceId(), b.tabId(), b.kind(), b.status(), null, b.ref()));
        LiveAgent m = CloseContract.verify(host.id(), agents, req);
        // закрываем тот же блок, что прошёл проверку, — по позиции в том же списке, а не повторным
        // поиском по короткому id (хвосты uuid двух блоков могут совпасть)
        LiveBlock target = live.get(agents.indexOf(m));
        unique(live, target.paneId(), host.id());
        try {
            ops.closeBlock(host, target.sessionId(), target.blockId());
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "Rex did not close block " + m.paneId() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public OpenedSession openSession(HostDef host, OpenRequest req) throws BackendException {
        if (req.argv() == null || req.argv().isEmpty()) throw new BackendException(Kind.INVALID, "empty command");
        if (LaunchArgs.hasControlChars(req.cwd())) throw new BackendException(Kind.INVALID, "cwd contains control characters");
        if (LaunchArgs.hasControlChars(req.label())) throw new BackendException(Kind.INVALID, "label contains control characters");
        if (LaunchArgs.anyControlChars(req.argv())) throw new BackendException(Kind.INVALID, "command contains control characters");
        String label = req.label() == null || req.label().isBlank() ? "restored" : req.label();
        if (label.length() > MAX_LABEL) label = label.substring(0, MAX_LABEL);
        try {
            String[] ids = ops.openSession(host, label, req.cwd(), req.argv());
            return new OpenedSession(RexControl.shortId(ids[0]), RexControl.shortId(ids[1]));
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "Rex did not open a session: " + e.getMessage(), e);
        }
    }

    @Override
    public String preview(HostDef host, String paneId, int lines) throws BackendException {
        LiveBlock b = block(host, paneId);
        try {
            return ops.screen(host, b.sessionId(), b.blockId(), Math.max(1, Math.min(lines, 200)));
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "Rex did not return the terminal: " + e.getMessage(), e);
        }
    }

    /** Команда перезапуска, сообщённая самим агентом (argv с программой); другая программа — null. */
    @Override
    public List<String> launchArgv(HostDef host, String paneId, String agentKind) throws BackendException {
        LiveBlock b = block(host, paneId);
        if (b.ref() == null || !b.ref().confirmed() || b.resumeCommand() == null || b.resumeCommand().isEmpty()) return null;
        String prog = SessionRefs.canonicalKind(baseName(b.resumeCommand().get(0)));
        return agentKind.equals(prog) ? b.resumeCommand() : null;
    }

    private static String baseName(String p) {
        int i = p == null ? -1 : p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }
}
