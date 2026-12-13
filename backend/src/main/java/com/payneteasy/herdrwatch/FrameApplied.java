package com.payneteasy.herdrwatch;

import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.HostState;

/**
 * Внутреннее CDI-событие: Registry применил CONNECTED-кадр хоста. Несёт прежнее и
 * новое состояние, чтобы наблюдатели (напр. Telegram-оповещения) могли надёжно
 * диффить статусы агентов. Не сериализуется, наружу не отдаётся.
 *
 * <p>{@code source} — конфигурация, с которой был запущен источник кадра: кадр, задержавшийся
 * после перенастройки хоста, не должен попасть в записи под новой привязкой (design D13).
 */
public record FrameApplied(HostState prev, HostState now, HostDef source) {

    /** Кадр без сведений об источнике (тесты, старые вызовы). */
    public FrameApplied(HostState prev, HostState now) {
        this(prev, now, null);
    }
}
