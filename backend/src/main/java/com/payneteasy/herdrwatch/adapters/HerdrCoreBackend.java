package com.payneteasy.herdrwatch.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.sessions.LaunchArgs;
import com.payneteasy.herdrwatch.sessions.SessionRefs;
import com.payneteasy.herdrwatch.source.HerdrCoreClient;
import com.payneteasy.herdrwatch.source.HerdrCoreSnapshot;
import com.payneteasy.herdrwatch.source.HerdrCoreSnapshot.Terminal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * herdr-core (движок herdr app, task 3.3): JSON-RPC на сокете ядра, никогда CLI {@code hc}.
 * Закрытие — {@code terminal.kill} проверенного терминала (и {@code terminal.rm}, чтобы не висел
 * завершённым); открытие — {@code terminal.run} с argv напрямую (без shell-строки) в нужном каталоге.
 */
public class HerdrCoreBackend implements AgentBackend {

    private final Function<HostDef, HerdrCoreClient.Rpc> rpcFor;

    public HerdrCoreBackend() {
        this(HerdrCoreClient::rpc);
    }

    HerdrCoreBackend(Function<HostDef, HerdrCoreClient.Rpc> rpcFor) {
        this.rpcFor = rpcFor;
    }

    @Override
    public String name() {
        return "HERDR_CORE";
    }

    private List<Terminal> terminals(HostDef host) throws BackendException {
        HerdrCoreClient.Rpc rpc = rpcFor.apply(host);
        try {
            HerdrCoreSnapshot.Result r = HerdrCoreSnapshot.fetch(rpc, HerdrCoreClient.home(host, rpc));
            if (!r.complete()) throw new IOException("a Claude session file could not be read");
            return r.terminals();
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr-core on " + host.id() + " did not answer: " + e.getMessage(), e);
        }
    }

    private Terminal terminal(HostDef host, String address) throws BackendException {
        for (Terminal t : terminals(host)) if (t.address().equals(address)) return t;
        throw new BackendException(Kind.CONFLICT, "no agent in herdr-core terminal " + address + " on " + host.id());
    }

    @Override
    public List<LiveAgent> listAgents(HostDef host) throws BackendException {
        List<LiveAgent> out = new ArrayList<>();
        for (Terminal t : terminals(host)) {
            out.add(new LiveAgent(t.address(), t.workspaceId(), t.tabId(), t.kind(), t.status(), t.cwd(), t.ref()));
        }
        return out;
    }

    @Override
    public void closeSession(HostDef host, CloseRequest req) throws BackendException {
        LiveAgent m = CloseContract.verify(host.id(), listAgents(host), req);
        HerdrCoreClient.Rpc rpc = rpcFor.apply(host);
        try {
            rpc.call("terminal.kill", Map.of("terminal", m.paneId()));
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr-core did not end terminal " + m.paneId() + ": " + e.getMessage(), e);
        }
        try {
            rpc.call("terminal.rm", Map.of("terminal", m.paneId()));   // завершённый — убрать из списка
        } catch (IOException ignored) {
            // программа уже закрыта; запись о завершённом терминале не мешает
        }
    }

    @Override
    public OpenedSession openSession(HostDef host, OpenRequest req) throws BackendException {
        if (req.argv() == null || req.argv().isEmpty()) throw new BackendException(Kind.INVALID, "empty command");
        if (LaunchArgs.hasControlChars(req.cwd())) throw new BackendException(Kind.INVALID, "cwd contains control characters");
        if (LaunchArgs.hasControlChars(req.label())) throw new BackendException(Kind.INVALID, "label contains control characters");
        if (LaunchArgs.anyControlChars(req.argv())) throw new BackendException(Kind.INVALID, "command contains control characters");
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("argv", req.argv());   // программа и аргументы без изменений — не shell-строка
        p.put("cwd", req.cwd());
        p.put("no_parent", true);
        p.put("no_notify", true);
        p.put("labels", Map.of("herdr-watch.restored", "1"));
        try {
            JsonNode r = rpcFor.apply(host).call("terminal.run", p);
            String address = r.path("address").asText(null);
            if (address == null) throw new IOException("terminal.run without an address");
            return new OpenedSession("core", address);
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr-core did not start the command: " + e.getMessage(), e);
        }
    }

    @Override
    public String preview(HostDef host, String paneId, int lines) throws BackendException {
        terminal(host, paneId);
        try {
            JsonNode r = rpcFor.apply(host).call("terminal.read", Map.of("terminal", paneId, "lines", Math.max(0, Math.min(lines, 200))));
            String text = r.path("text").asText("");
            String[] all = text.split("\n", -1);
            int end = all.length;
            while (end > 0 && all[end - 1].isBlank()) end--;
            int start = Math.max(0, end - Math.max(1, Math.min(lines, 200)));
            return String.join("\n", java.util.Arrays.copyOfRange(all, start, end)) + "\n";
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr-core did not return the terminal: " + e.getMessage(), e);
        }
    }

    /** Командная строка процесса переднего плана (полный argv — ядро его отдаёт). */
    @Override
    public List<String> launchArgv(HostDef host, String paneId, String agentKind) throws BackendException {
        Terminal t = terminal(host, paneId);
        if (t.foregroundArgv().isEmpty()) return null;
        String first = t.foregroundArgv().get(0);
        int slash = first.lastIndexOf('/');
        String prog = SessionRefs.canonicalKind(slash >= 0 ? first.substring(slash + 1) : first);
        return agentKind.equals(prog) ? t.foregroundArgv() : null;
    }
}
