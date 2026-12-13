package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.source.SourceManager;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Optional;

/** Выбор адаптера: по хосту (его data source) или по имени рантайма из записи. */
@ApplicationScoped
public class AgentBackends {

    @Inject SourceManager sourceManager;

    private final AgentBackend herdrTui = new HerdrTuiBackend();
    private final AgentBackend herdrCore = new HerdrCoreBackend();
    private AgentBackend rex = new RexBackend(id -> Optional.empty());

    @PostConstruct
    void init() {
        // адаптер Rex ходит через соединение источника хоста — одно соединение на хост
        rex = new RexBackend(id -> sourceManager.rexSource(id));
    }

    public AgentBackend forHost(HostDef host) {
        return switch (host.dataSource()) {
            case REX -> rex;
            case HERDR_CORE -> herdrCore;
            default -> herdrTui;
        };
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
