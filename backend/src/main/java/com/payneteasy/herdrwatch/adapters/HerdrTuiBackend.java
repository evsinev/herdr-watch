package com.payneteasy.herdrwatch.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.SessionRef;
import com.payneteasy.herdrwatch.sessions.LaunchArgs;
import com.payneteasy.herdrwatch.sessions.SessionRefs;
import com.payneteasy.herdrwatch.source.HerdrControl;
import com.payneteasy.herdrwatch.source.Shell;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * herdr TUI (design D4, task 3.2). Все вызовы — в тот же herdr и тем же транспортом, что и
 * чтение хоста ({@link HerdrControl}: SOCKET → socket API, COMMAND → CLI).
 *
 * <p>Закрывается всегда только панель: у herdr нет условного закрытия, и workspace целиком в окне
 * гонки задел бы добавленную туда чужую панель. Последняя панель workspace закрывает его сама
 * (проверено на тестовом workspace).
 */
public class HerdrTuiBackend implements AgentBackend {

    /** Операции herdr (в тестах — подмена, в работе — {@link HerdrControl}). */
    interface Ops {
        JsonNode agentList(HostDef host) throws IOException;
        void paneClose(HostDef host, String paneId) throws IOException;
        String[] workspaceCreate(HostDef host, String cwd, String label) throws IOException;
        void paneRun(HostDef host, String paneId, String line) throws IOException;
        String paneRead(HostDef host, String paneId, int lines) throws IOException;
    }

    static final Ops HERDR = new Ops() {
        @Override public JsonNode agentList(HostDef h) throws IOException { return HerdrControl.agentList(h); }
        @Override public void paneClose(HostDef h, String p) throws IOException { HerdrControl.paneClose(h, p); }
        @Override public String[] workspaceCreate(HostDef h, String c, String l) throws IOException {
            return HerdrControl.workspaceCreate(h, c, l);
        }
        @Override public void paneRun(HostDef h, String p, String line) throws IOException { HerdrControl.paneRun(h, p, line); }
        @Override public String paneRead(HostDef h, String p, int n) throws IOException { return HerdrControl.paneRead(h, p, n); }
    };

    static final int MAX_LABEL = 80;

    private final Ops ops;

    public HerdrTuiBackend() {
        this(HERDR);
    }

    HerdrTuiBackend(Ops ops) {
        this.ops = ops;
    }

    @Override
    public String name() {
        return "HERDR_TUI";
    }

    @Override
    public List<LiveAgent> listAgents(HostDef host) throws BackendException {
        JsonNode agents;
        try {
            agents = ops.agentList(host);
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr on " + host.id() + " did not answer: " + e.getMessage(), e);
        }
        List<LiveAgent> out = new ArrayList<>();
        for (JsonNode a : agents) {
            JsonNode s = a.get("agent_session");
            SessionRef ref = (s != null && s.isObject())
                    ? SessionRefs.fromHerdr(text(s, "agent") != null ? text(s, "agent") : text(a, "agent"),
                            text(s, "kind"), text(s, "value"))
                    : null;
            out.add(new LiveAgent(text(a, "pane_id"), text(a, "workspace_id"), text(a, "tab_id"),
                    SessionRefs.canonicalKind(text(a, "agent")), text(a, "agent_status"), text(a, "cwd"), ref));
        }
        return out;
    }

    @Override
    public void closeSession(HostDef host, CloseRequest req) throws BackendException {
        List<LiveAgent> matches = new ArrayList<>();
        for (LiveAgent a : listAgents(host)) {
            SessionRef r = a.session();
            if (r != null && r.confirmed() && r.agent().equals(req.agentKind())
                    && r.kind().equals(req.sessionRefKind()) && r.id().equals(req.sessionId())) {
                matches.add(a);
            }
        }
        if (matches.isEmpty()) {
            throw new BackendException(Kind.CONFLICT, "the session is not running on " + host.id() + " any more");
        }
        if (matches.size() > 1) {
            throw new BackendException(Kind.CONFLICT, "the session is open in " + matches.size()
                    + " panes on " + host.id() + " — close the extra ones first");
        }
        LiveAgent m = matches.get(0);
        if (!m.paneId().equals(req.paneId())) {
            throw new BackendException(Kind.CONFLICT, "the session moved to pane " + m.paneId() + " — reload and retry");
        }
        String status = m.status() == null ? "unknown" : m.status().toLowerCase();
        if (!req.force() && !status.equals("idle") && !status.equals("done")) {
            throw new BackendException(Kind.CONFLICT, "the agent is " + status + " — archive it when it is idle or done");
        }
        try {
            ops.paneClose(host, m.paneId());
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr did not close pane " + m.paneId() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public OpenedSession openSession(HostDef host, OpenRequest req) throws BackendException {
        if (req.argv() == null || req.argv().isEmpty()) throw new BackendException(Kind.INVALID, "empty command");
        // строка набирается в терминал: управляющий символ правит или отправляет её мимо кавычек (D11)
        if (LaunchArgs.hasControlChars(req.cwd())) throw new BackendException(Kind.INVALID, "cwd contains control characters");
        if (LaunchArgs.hasControlChars(req.label())) throw new BackendException(Kind.INVALID, "label contains control characters");
        if (LaunchArgs.anyControlChars(req.argv())) throw new BackendException(Kind.INVALID, "command contains control characters");
        String label = req.label() == null || req.label().isBlank() ? "restored" : req.label();
        if (label.length() > MAX_LABEL) label = label.substring(0, MAX_LABEL);

        String[] created;
        try {
            created = ops.workspaceCreate(host, req.cwd(), label);
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr did not create a workspace: " + e.getMessage(), e);
        }
        String pane = created[1];
        try {
            ops.paneRun(host, pane, Shell.join(req.argv()));
        } catch (IOException e) {
            // откат — только созданная нами панель (последняя панель закроет и наш workspace)
            try {
                ops.paneClose(host, pane);
            } catch (IOException ignored) {
                // панель могла уже исчезнуть; ничего чужого не трогаем
            }
            throw new BackendException(Kind.UNAVAILABLE, "herdr did not start the command: " + e.getMessage(), e);
        }
        return new OpenedSession(created[0], pane);
    }

    @Override
    public String preview(HostDef host, String paneId, int lines) throws BackendException {
        int n = Math.max(1, Math.min(lines, 200));
        try {
            return ops.paneRead(host, paneId, n);
        } catch (IOException e) {
            throw new BackendException(Kind.UNAVAILABLE, "herdr did not return the pane: " + e.getMessage(), e);
        }
    }

    private static String text(JsonNode n, String key) {
        JsonNode v = n.get(key);
        return (v == null || v.isNull()) ? null : v.asText();
    }
}
