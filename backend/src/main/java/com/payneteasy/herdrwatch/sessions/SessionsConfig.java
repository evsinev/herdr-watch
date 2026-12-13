package com.payneteasy.herdrwatch.sessions;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.Map;

/** Архив и восстановление сессий (openspec change add-session-archive). */
@ConfigMapping(prefix = "herdr-watch.sessions")
public interface SessionsConfig {

    /**
     * Шаблоны команды восстановления по виду агента (design D3): {@code {args}} — сохранённые
     * флаги запуска, {@code {id}} — session id. Шаблон — доверенная конфигурация оператора;
     * значения из записи подставляются отдельными аргументами, не текстом.
     */
    Map<String, String> resume();

    /** Сколько ждать, пока восстановленный агент сообщит тот же session id. */
    @WithDefault("60s")
    Duration restoreTimeout();

    /** Копировать транскрипт при архиве (Claude Code): иначе cleanupPeriodDays его удалит. */
    @WithDefault("true")
    boolean transcriptBackup();
}
