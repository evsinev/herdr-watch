package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.adapters.BackendException.Kind;
import com.payneteasy.herdrwatch.model.HostDef;

import java.util.List;

/**
 * Заглушка рантайма, адаптер которого ещё не сделан (tasks 3.3 herdr-core, 3.4 Rex): любое
 * действие — 501, кнопки в UI выключены с подсказкой. Rex в будущем — через control WebSocket
 * ({@code RexSource}), никогда не через CLI {@code rex}.
 */
public class NotImplementedBackend implements AgentBackend {

    private final String name;
    private final String label;

    public NotImplementedBackend(String name, String label) {
        this.name = name;
        this.label = label;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean canAct() {
        return false;
    }

    public BackendException notImplemented() {
        return no();
    }

    private BackendException no() {
        return new BackendException(Kind.NOT_IMPLEMENTED, label + " cannot archive or restore sessions yet");
    }

    @Override public List<LiveAgent> listAgents(HostDef host) throws BackendException { throw no(); }
    @Override public void closeSession(HostDef host, CloseRequest req) throws BackendException { throw no(); }
    @Override public OpenedSession openSession(HostDef host, OpenRequest req) throws BackendException { throw no(); }
    @Override public String preview(HostDef host, String paneId, int lines) throws BackendException { throw no(); }
    @Override public List<String> launchArgv(HostDef host, String paneId, String kind) throws BackendException { throw no(); }
}
