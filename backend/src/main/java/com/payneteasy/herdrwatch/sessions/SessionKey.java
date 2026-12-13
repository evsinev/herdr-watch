package com.payneteasy.herdrwatch.sessions;

/**
 * Ключ разговора (design D1): один и тот же для записи, проверки дублей и блокировки (D10).
 * Хранилище сессий, а не хост: herdr и Rex на одной машине под одним пользователем делят разговоры.
 */
public record SessionKey(String sessionStore, String agentKind, String sessionRefKind, String agentSessionId) {}
