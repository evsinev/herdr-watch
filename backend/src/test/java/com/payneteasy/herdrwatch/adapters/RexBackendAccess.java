package com.payneteasy.herdrwatch.adapters;

import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.source.RexSource;

import java.io.IOException;
import java.util.Optional;

/** Тестовый доступ к пакетной проверке источника {@link RexBackend}. */
public final class RexBackendAccess {

    private RexBackendAccess() {}

    public static RexSource verify(Optional<RexSource> found, HostDef host) throws IOException {
        return RexBackend.verifiedSource(found, host);
    }
}
