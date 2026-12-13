package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.Health;
import com.payneteasy.herdrwatch.model.Model.HostState;

/**
 * «Неизвестно — не значит нет» (design D12): по состоянию хоста можно судить, только если он
 * CONNECTED, последний кадр полный, получен источником с текущей конфигурацией хоста и не
 * старше {@code max(3 × pollInterval, 15 s)}.
 */
public final class HostFreshness {

    private HostFreshness() {}

    public static long maxAgeSeconds(HostDef def) {
        return Math.max(3L * Math.max(def.pollInterval(), 1), 15L);
    }

    public static boolean fresh(HostDef def, HostState st, long nowEpochSeconds) {
        if (def == null || st == null) return false;
        if (st.health() != Health.CONNECTED || !st.complete() || st.lastUpdate() == null) return false;
        // кадр от источника, запущенного со старой конфигурацией хоста, о текущей ничего не говорит
        if (st.source() != null && !st.source().equals(def)) return false;
        return nowEpochSeconds - st.lastUpdate() <= maxAgeSeconds(def);
    }
}
