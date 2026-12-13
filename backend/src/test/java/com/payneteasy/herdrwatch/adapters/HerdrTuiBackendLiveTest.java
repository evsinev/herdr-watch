package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.adapters.AgentBackend.CloseRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.OpenRequest;
import com.payneteasy.herdrwatch.adapters.AgentBackend.OpenedSession;
import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.source.HerdrControl;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Живая проверка адаптера на локальном herdr — только по флагу {@code -Dherdr.live=true}, в CI не
 * запускается. Работает исключительно со своим workspace {@code hw-test-…}: создаёт его, читает,
 * закрывает только свою панель. Чужие workspace и панели не трогает.
 */
@EnabledIfSystemProperty(named = "herdr.live", matches = "true")
class HerdrTuiBackendLiveTest {

    @ParameterizedTest
    @EnumSource(value = DataSource.class, names = {"COMMAND", "SOCKET"})
    void opensReadsAndClosesItsOwnTestWorkspace(DataSource ds) throws Exception {
        String home = System.getenv("HOME");
        String socket = System.getProperty("herdr.socket", home + "/.config/herdr/herdr.sock");
        HostDef host = new HostDef("live", "local", System.getProperty("herdr.path", "/opt/homebrew/bin/herdr"),
                2, 5, true, null, true, ds, ds == DataSource.SOCKET ? socket : null);
        HerdrTuiBackend backend = new HerdrTuiBackend();
        Path cwd = Files.createTempDirectory("hw-test cwd ");   // пробел в пути — тоже данные
        String marker = "hw-live-" + UUID.randomUUID();
        String label = "hw-test-" + ds.name().toLowerCase();

        OpenedSession opened = backend.openSession(host, new OpenRequest(cwd.toString(), label,
                List.of("printf", "%s:%s\\n", marker, "a'b; echo pwned")));
        try {
            String screen = "";
            for (int i = 0; i < 30 && !screen.contains(marker + ":a'b; echo pwned"); i++) {
                Thread.sleep(200);
                screen = backend.preview(host, opened.paneId(), 20);
            }
            assertTrue(screen.contains(marker + ":a'b; echo pwned"), "команда выполнена как данные: " + screen);
            assertFalse(screen.contains("\npwned"), "внедрённая команда не выполнилась");

            // в нашей панели нет агента с разговором — контракт закрытия отказывает, ничего не закрыв
            BackendException e = assertThrows(BackendException.class, () -> backend.closeSession(host,
                    new CloseRequest("claude", "id", "no-such-session", opened.paneId(), true)));
            assertEquals(BackendException.Kind.CONFLICT, e.kind());
            assertTrue(backend.listAgents(host) != null);
        } finally {
            HerdrControl.paneClose(host, opened.paneId());   // только своя панель; workspace закроется сам
        }
        assertThrows(Exception.class, () -> backend.preview(host, opened.paneId(), 1), "панель закрыта");
        // последняя панель закрывает и workspace — пустого workspace с shell не остаётся
        assertFalse(HerdrControl.workspaceIds(host).contains(opened.workspaceId()), "workspace закрыт вместе с панелью");
    }
}
