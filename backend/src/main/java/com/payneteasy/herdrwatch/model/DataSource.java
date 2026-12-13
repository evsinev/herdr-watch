package com.payneteasy.herdrwatch.model;

/**
 * Способ получения данных herdr для конкретного хоста.
 *
 * <ul>
 *   <li>{@link #COMMAND} — spawn CLI herdr (bash/ssh + jq), как исторически. Дефолт и fallback.</li>
 *   <li>{@link #SOCKET}  — прямое подключение к unix-сокету herdr (socket API, NDJSON), без subprocess/jq.</li>
 *   <li>{@link #REX}     — не herdr, а терминал Rex: его управляющий API (WebSocket на unix-сокете
 *       сервера Rex), без запуска CLI {@code rex}. См. {@code source/RexSource}.</li>
 * </ul>
 */
public enum DataSource {
    COMMAND,
    SOCKET,
    REX,
    /** herdr-core ({@code hc}, движок herdr app): JSON-RPC 2.0 на его unix-сокете, без CLI. */
    HERDR_CORE;

    /** Лениво распарсить значение из REST/JSON: null/пустое/неизвестное → {@link #COMMAND}. */
    public static DataSource parse(String s) {
        if (s == null || s.isBlank()) return COMMAND;
        try {
            return valueOf(s.trim().toUpperCase().replace('-', '_'));
        } catch (IllegalArgumentException e) {
            return COMMAND;
        }
    }
}
