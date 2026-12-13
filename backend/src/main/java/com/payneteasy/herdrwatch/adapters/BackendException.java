package com.payneteasy.herdrwatch.adapters;

/** Отказ адаптера; {@link Kind} отображается в HTTP-код. */
public class BackendException extends Exception {

    public enum Kind {
        /** 409 — состояние не то, что ожидали (разговор переехал, агент занят, уже запущен). */
        CONFLICT,
        /** 503 — рантайм не ответил или ответил неполно: состояние неизвестно. */
        UNAVAILABLE,
        /** 422 — данные нельзя выполнить (управляющие символы и т.п.). */
        INVALID,
        /** 501 — рантайм пока не поддерживает действие. */
        NOT_IMPLEMENTED
    }

    private final Kind kind;

    public BackendException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public BackendException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public int httpStatus() {
        return switch (kind) {
            case CONFLICT -> 409;
            case UNAVAILABLE -> 503;
            case INVALID -> 422;
            case NOT_IMPLEMENTED -> 501;
        };
    }
}
