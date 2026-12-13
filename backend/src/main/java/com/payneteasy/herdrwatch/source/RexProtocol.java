package com.payneteasy.herdrwatch.source;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.quarkus.runtime.annotations.RegisterForReflection;

import java.util.List;
import java.util.Map;

/**
 * DTO управляющего протокола Rex ({@code rex.control.v1}, API revision 31): JSON-объект на одно
 * WebSocket-сообщение. Указаны только используемые поля — остальное игнорируется (Rex добавляет
 * поля в новых ревизиях, протокол обязывает их пропускать). Контракт — {@code GET /llms.txt}
 * самого сервера и {@code rex api describe <method> --json}.
 *
 * <p>Конверт входящих сообщений типизирован, а {@code payload} оставлен деревом: его форма зависит
 * от метода/события и разбирается по месту в {@link RexSource} уже в конкретный record.
 */
@RegisterForReflection(targets = {
        RexProtocol.Hello.class,
        RexProtocol.ClientInfo.class,
        RexProtocol.Request.class,
        RexProtocol.Incoming.class,
        RexProtocol.ErrorBody.class,
        RexProtocol.AttachAllArgs.class,
        RexProtocol.SessionArg.class,
        RexProtocol.BlockCall.class,
        RexProtocol.WindowLabelArgs.class,
        RexProtocol.SessionList.class,
        RexProtocol.SessionRef.class,
        RexProtocol.SessionView.class,
        RexProtocol.WindowView.class,
        RexProtocol.LayerView.class,
        RexProtocol.BlockRef.class,
        RexProtocol.ProgramStatus.class,
        RexProtocol.StatusRecord.class,
        RexProtocol.TitleResult.class,
        RexProtocol.ResumeRecords.class,
        RexProtocol.ResumeRecord.class,
        RexProtocol.ProcessResult.class,
        RexProtocol.ProcessInfo.class,
})
final class RexProtocol {

    private RexProtocol() {}

    static final String SUBPROTOCOL = "rex.control.v1";
    /** Ревизия API, под формы которой написан этот клиент (сервер переводит старшие ревизии вниз). */
    static final int API_REVISION = 31;
    static final String TERMINAL = "com.superlogical.terminal";

    static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    // --- исходящие ---

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Hello(String type, @JsonProperty("api_revision") int apiRevision, ClientInfo client) {
        static Hello of(String version) {
            return new Hello("hello", API_REVISION, new ClientInfo("other", "herdr-watch", version));
        }
    }

    record ClientInfo(String kind, String name, String version) {}

    record Request(String type, String id, String method, Object payload) {
        static Request of(String id, String method, Object payload) {
            return new Request("request", id, method, payload);
        }
    }

    record AttachAllArgs(@JsonProperty("event_scope") String eventScope) {}

    record SessionArg(@JsonProperty("session_id") String sessionId) {}

    /** {@code session.set_window_label}: пустая метка — вернуть метку по умолчанию. */
    record WindowLabelArgs(@JsonProperty("session_id") String sessionId,
                           @JsonProperty("window_id") String windowId,
                           String label) {}

    /** Вызов метода блока: аргументы самого метода — под {@code args}. */
    record BlockCall(@JsonProperty("session_id") String sessionId,
                     @JsonProperty("block_id") String blockId,
                     Map<String, Object> args) {}

    // --- входящие ---

    /** welcome / response / event — различаются по {@code type}. */
    record Incoming(String type, String protocol, String id, Long seq, JsonNode payload, ErrorBody error) {}

    record ErrorBody(String code, String message, Integer status) {}

    // --- результаты методов ---

    record SessionList(List<SessionRef> sessions) {}

    record SessionRef(@JsonProperty("session_id") String sessionId, String label) {}

    record SessionView(
            @JsonProperty("session_id") String sessionId,
            String label,
            @JsonProperty("active_window_id") String activeWindowId,
            List<WindowView> windows
    ) {}

    record WindowView(
            @JsonProperty("window_id") String windowId,
            String label,
            @JsonProperty("focused_block_id") String focusedBlockId,
            List<LayerView> layers
    ) {}

    record LayerView(@JsonProperty("layer_id") String layerId, String kind, List<BlockRef> blocks) {}

    record BlockRef(
            @JsonProperty("block_id") String blockId,
            String label,
            @JsonProperty("creator_name") String creatorName
    ) {}

    /** {@code com.superlogical.terminal.program_status}: записи OSC 7501 терминала. */
    record ProgramStatus(List<StatusRecord> records) {}

    record StatusRecord(
            String id,              // null — корневая запись
            String state,           // idle | working | done | blocked | error
            String app,
            @JsonProperty("effective_app") String effectiveApp,
            String kind,            // для blocked: permission | question | auth
            String msg,
            String title
    ) {}

    record TitleResult(String title) {}

    /**
     * {@code com.superlogical.terminal.program_resume_records}: команды перезапуска программ
     * (OSC 7577). {@code command} может содержать секрет (токен во флаге) — не логировать.
     */
    record ResumeRecords(List<ResumeRecord> records) {}

    record ResumeRecord(
            String program,
            String cwd,
            Boolean chosen,          // запись, которую выполнит перезапуск терминала
            Boolean trusted,
            String source,           // null — сообщила сама программа; "detected" — Rex собрал сам
            List<String> command     // argv, начиная с программы
    ) {}

    /** {@code com.superlogical.terminal.process}: нам нужен только каталог процесса переднего плана. */
    record ProcessResult(ProcessInfo foreground) {}

    record ProcessInfo(String name, String cwd) {}
}
