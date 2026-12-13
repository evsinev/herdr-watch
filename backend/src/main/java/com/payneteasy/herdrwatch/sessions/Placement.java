package com.payneteasy.herdrwatch.sessions;

/**
 * Где разговор открыт: хост, рантайм, панель. Живые размещения пересобираются из каждого кадра;
 * в записи хранится только последнее ({@code lastPlacement}) — без времени наблюдения, чтобы
 * файл не переписывался на каждый кадр.
 *
 * @param backend   HERDR_TUI | HERDR_CORE | REX
 * @param confirmed session id подтверждён агентом (herdr); false — кандидат из команды Rex
 */
public record Placement(
        String hostId,
        String backend,
        String paneId,
        String workspaceId,
        String tabId,
        String status,
        boolean confirmed,
        String title
) {}
