package com.payneteasy.herdrwatch.model;

import com.payneteasy.herdrwatch.HostsConfig;

/**
 * Плоское runtime-описание одного хоста. В отличие от {@link HostsConfig.Host}
 * (SmallRye ConfigMapping-прокси, экземпляр которого не создать вручную), это
 * обычный record — его можно собрать из bootstrap-конфига, из CRUD-запроса или
 * из state-файла и передать в {@link com.payneteasy.herdrwatch.source.SshSource}.
 *
 * Модель «одно ssh-соединение на хост» не меняется — меняется только носитель
 * параметров источника.
 */
public record HostDef(
        String id,
        String host,
        String herdrPath,
        int pollInterval,
        int reconnectDelay,
        boolean enabled,
        String sshExtraOpts,     // nullable — необязательный override опций ssh
        boolean local,           // true — читать локальный herdr без ssh
        DataSource dataSource,   // command (CLI, дефолт) | socket (unix-сокет herdr) | rex
        String socketPath,       // nullable — путь к сокету для socket/rex (иначе дефолт)
        RexGrouping rexGrouping, // только для rex: группировать по сессии Rex или по агенту
        boolean rexStatusEmoji,  // только для rex: эмодзи статуса агента в начале метки окна Rex
        // Хранилище сессий (машина + пользователь + ~/.claude), к которому ведёт хост. null —
        // по умолчанию: local для локальных хостов, своё для каждого удалённого (design D13).
        String sessionStore,
        // Подключение, к которому привязано хранилище, если хост с тех пор перенастроили.
        // null — привязано к текущему подключению (подтверждено).
        String sessionStoreEndpoint
) {
    /** Имя хранилища сессий, задаваемое пользователем. */
    public static final java.util.regex.Pattern SESSION_STORE =
            java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    /** Нормализуем: старые state-файлы без полей дадут null → COMMAND / SESSION. */
    public HostDef {
        if (dataSource == null) dataSource = DataSource.COMMAND;
        if (rexGrouping == null) rexGrouping = RexGrouping.SESSION;
        if (sessionStore != null && sessionStore.isBlank()) sessionStore = null;
        if (sessionStoreEndpoint != null && sessionStoreEndpoint.isBlank()) sessionStoreEndpoint = null;
    }

    /** Хост без явного хранилища сессий. */
    public HostDef(String id, String host, String herdrPath, int pollInterval, int reconnectDelay,
                   boolean enabled, String sshExtraOpts, boolean local, DataSource dataSource,
                   String socketPath, RexGrouping rexGrouping, boolean rexStatusEmoji) {
        this(id, host, herdrPath, pollInterval, reconnectDelay, enabled, sshExtraOpts, local,
                dataSource, socketPath, rexGrouping, rexStatusEmoji, null, null);
    }

    /**
     * Хранилище сессий, к которому ведёт хост: локальные хосты по умолчанию делят {@code local}
     * (herdr-watch работает от того же пользователя), удалённые — каждый своё: ssh может войти
     * другим пользователем, а два адреса — оказаться разными машинами. Объединение — только явное.
     */
    public String effectiveSessionStore() {
        if (sessionStore != null) return sessionStore;
        return local ? "local" : "host:" + id;
    }

    /**
     * Отпечаток того, КАКОЙ herdr/Rex достигается: источник, локальность, ssh-таргет и опции,
     * сокет. herdrPath, интервалы и прочее сюда не входят — они не меняют машину и пользователя.
     */
    public String endpoint() {
        return dataSource.name()
                + "|" + (local ? "local" : "ssh:" + host)
                + "|" + (local || sshExtraOpts == null ? "" : sshExtraOpts.trim())
                + "|" + (socketPath != null ? socketPath : "default");
    }

    /** Привязка к хранилищу подтверждена: хост ведёт туда же, куда при последнем подтверждении. */
    public boolean sessionStoreConfirmed() {
        return sessionStoreEndpoint == null || sessionStoreEndpoint.equals(endpoint());
    }

    public HostDef withSessionStoreEndpoint(String pinned) {
        return new HostDef(id, host, herdrPath, pollInterval, reconnectDelay, enabled, sshExtraOpts,
                local, dataSource, socketPath, rexGrouping, rexStatusEmoji, sessionStore, pinned);
    }

    /** Хост без настроек Rex (группировка по сессии). */
    public HostDef(String id, String host, String herdrPath, int pollInterval, int reconnectDelay,
                   boolean enabled, String sshExtraOpts, boolean local, DataSource dataSource,
                   String socketPath) {
        this(id, host, herdrPath, pollInterval, reconnectDelay, enabled, sshExtraOpts, local,
                dataSource, socketPath, RexGrouping.SESSION, false);
    }

    /** Собрать из bootstrap-записи application.yaml. */
    public static HostDef from(HostsConfig.Host h) {
        return new HostDef(
                h.id(),
                h.host(),
                h.herdrPath(),
                h.pollInterval(),
                h.reconnectDelay(),
                h.enabled(),
                h.sshExtraOpts().orElse(null),
                h.local(),
                h.dataSource(),
                h.socketPath().orElse(null),
                h.rexGrouping(),
                h.rexStatusEmoji(),
                h.sessionStore().orElse(null),
                null
        );
    }
}
