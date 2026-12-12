package com.payneteasy.herdrwatch.model;

/**
 * Как хост Rex раскладывает агентов по группам (воркспейсам) дашборда.
 *
 * <ul>
 *   <li>{@link #SESSION} — группа = сессия Rex, подпись группы = имя сессии (дефолт);</li>
 *   <li>{@link #AGENT}   — у каждого агента своя группа, подписанная названием его сессии
 *       (заголовок терминала, который ставит агент), а строка агента показывает, что он
 *       делает сейчас (msg статуса). Так агентов не нужно разносить по сессиям Rex.</li>
 * </ul>
 */
public enum RexGrouping {
    SESSION,
    AGENT;

    /** null/пустое/неизвестное → {@link #SESSION}. */
    public static RexGrouping parse(String s) {
        if (s == null || s.isBlank()) return SESSION;
        try {
            return valueOf(s.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return SESSION;
        }
    }
}
