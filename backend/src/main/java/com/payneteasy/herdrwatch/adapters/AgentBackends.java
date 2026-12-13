package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;

import jakarta.enterprise.context.ApplicationScoped;

/** Выбор адаптера: по хосту (его data source) или по имени рантайма из записи. */
@ApplicationScoped
public class AgentBackends {

    private final AgentBackend herdrTui = new HerdrTuiBackend();
    private final AgentBackend herdrCore = new NotImplementedBackend("HERDR_CORE", "herdr-core");
    private final AgentBackend rex = new NotImplementedBackend("REX", "Rex");

    public AgentBackend forHost(HostDef host) {
        return host.dataSource() == DataSource.REX ? rex : herdrTui;
    }

    public AgentBackend byName(String name) {
        if (name == null) return herdrTui;
        return switch (name) {
            case "REX" -> rex;
            case "HERDR_CORE" -> herdrCore;
            default -> herdrTui;
        };
    }
}
