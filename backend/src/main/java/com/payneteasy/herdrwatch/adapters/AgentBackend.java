package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.SessionRef;

import java.util.List;

/**
 * Рантайм, в котором живут терминалы агентов (design D4): herdr TUI, herdr-core, Rex. Один
 * интерфейс для архива и восстановления; каждый адаптер действует на тот же экземпляр и тем же
 * транспортом, каким хост читается.
 */
public interface AgentBackend {

    /** HERDR_TUI | HERDR_CORE | REX — как {@code Placement.backend}. */
    String name();

    /** Умеет ли рантайм архивировать и восстанавливать (заглушки — нет: 501 до любых действий). */
    default boolean canAct() {
        return true;
    }

    /** Свежий список агентов хоста. Ошибка или неполный ответ — исключение, а не пустой список. */
    List<LiveAgent> listAgents(HostDef host) throws BackendException;

    /**
     * Закрыть терминал разговора по контракту закрытия (D4): прямо перед закрытием свежий список
     * должен показать ровно одного агента с этим разговором, в этой панели, в idle/done (если не
     * {@code force}). Несовпадение — {@link BackendException.Kind#CONFLICT}, ничего не закрыто.
     */
    void closeSession(HostDef host, CloseRequest req) throws BackendException;

    /** Открыть терминал в каталоге и набрать команду восстановления (D3, D11). */
    OpenedSession openSession(HostDef host, OpenRequest req) throws BackendException;

    /**
     * Полная командная строка агента в панели (argv с программой) — источник флагов запуска (D2).
     * null — агента этого вида в панели не видно.
     */
    List<String> launchArgv(HostDef host, String paneId, String agentKind) throws BackendException;

    /** Последние строки экрана панели — предпросмотр перед архивом. */
    String preview(HostDef host, String paneId, int lines) throws BackendException;

    /** Агент в свежем списке рантайма. {@code session} — null, если разговор не опознан. */
    record LiveAgent(String paneId, String workspaceId, String tabId, String kind, String status,
                     String cwd, SessionRef session) {}

    /** Что закрываем: разговор (вид, вид ссылки, id) и панель, в которой его видели. */
    record CloseRequest(String agentKind, String sessionRefKind, String sessionId, String paneId, boolean force) {}

    /** Что открываем: каталог, подпись и полная команда (argv, начиная с программы). */
    record OpenRequest(String cwd, String label, List<String> argv) {}

    record OpenedSession(String workspaceId, String paneId) {}
}
