package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.adapters.AgentBackend.CloseRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.LiveAgent;
import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.Model.SessionRef;

import java.util.ArrayList;
import java.util.List;

/**
 * Контракт закрытия (design D4), общий для всех рантаймов: по свежему списку — ровно один
 * подтверждённый агент с этим разговором, в той же панели, в idle/done (если не force). Иначе
 * CONFLICT, и ничего не закрывается.
 */
final class CloseContract {

    private CloseContract() {}

    static LiveAgent verify(String hostId, List<LiveAgent> live, CloseRequest req) throws BackendException {
        List<LiveAgent> matches = new ArrayList<>();
        for (LiveAgent a : live) {
            SessionRef r = a.session();
            if (r != null && r.confirmed() && r.agent().equals(req.agentKind())
                    && r.kind().equals(req.sessionRefKind()) && r.id().equals(req.sessionId())) {
                matches.add(a);
            }
        }
        if (matches.isEmpty()) {
            throw new BackendException(Kind.CONFLICT, "the session is not running on " + hostId + " any more");
        }
        if (matches.size() > 1) {
            throw new BackendException(Kind.CONFLICT, "the session is open in " + matches.size()
                    + " panes on " + hostId + " — close the extra ones first");
        }
        LiveAgent m = matches.get(0);
        if (!m.paneId().equals(req.paneId())) {
            throw new BackendException(Kind.CONFLICT, "the session moved to pane " + m.paneId() + " — reload and retry");
        }
        String status = m.status() == null ? "unknown" : m.status().toLowerCase();
        if (!req.force() && !status.equals("idle") && !status.equals("done")) {
            throw new BackendException(Kind.CONFLICT, "the agent is " + status + " — archive it when it is idle or done");
        }
        return m;
    }
}
