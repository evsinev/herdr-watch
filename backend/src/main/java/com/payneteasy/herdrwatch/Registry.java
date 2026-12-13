package com.payneteasy.herdrwatch;

import com.payneteasy.herdrwatch.model.Model.HostState;
import com.payneteasy.herdrwatch.model.Model.Health;
import com.payneteasy.herdrwatch.model.Model.WorkspaceInfo;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.AgentInfo;
import com.payneteasy.herdrwatch.model.Model.StreamEvent;
import com.payneteasy.herdrwatch.usage.ClaudeUsage;
import com.payneteasy.herdrwatch.usage.UsageSource;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.operators.multi.processors.BroadcastProcessor;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.EnumMap;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Единственный источник истины для дашборда. Держит последнее известное
 * состояние каждого хоста и рассылает изменения всем SSE-подписчикам.
 *
 * Дашборд НИКОГДА не ходит к хостам напрямую — только сюда. Хост может
 * отваливаться и переподключаться, а UI всё равно видит консистентную картину.
 */
@ApplicationScoped
public class Registry {

    private static final Logger log = LoggerFactory.getLogger(Registry.class);

    private final Map<String, HostState> hosts = new ConcurrentHashMap<>();
    private final BroadcastProcessor<StreamEvent> bus = BroadcastProcessor.create();

    /**
     * Монотонный счётчик состояния, общий с SSE: инкрементится на каждую мутацию
     * (через {@link #emit}). Не убывает в пределах жизни процесса, сбрасывается при
     * рестарте. Используется Snapshot API как {@code sequence} и в {@code ETag}
     * (§3.3/§3.10 контракта). Содержимое SSE-событий и их вывод не меняет.
     */
    private final AtomicLong sequence = new AtomicLong(0);

    /** Внутреннее событие «применён CONNECTED-кадр» для наблюдателей (Telegram и т.п.). */
    @Inject Event<FrameApplied> frameEvents;

    /** Регистрируем хост в начальном состоянии (UNREACHABLE). */
    public void register(String id, String host) {
        HostState state = HostState.initial(id, host);
        hosts.put(id, state);
        emit("host_update", state);
    }

    /**
     * Применяем распарсенный кадр. ws/ag == null означает, что herdr на хосте
     * не ответил — соединение живо, но состояние DEGRADED (аналог твоего
     * `|| echo null` в удалённой jq-команде).
     */
    public void applyFrame(String id, Long ts,
                           List<WorkspaceInfo> ws, List<AgentInfo> ag,
                           boolean herdrOk) {
        applyFrame(id, ts, ws, ag, herdrOk, herdrOk);
    }

    /**
     * То же, с явной полнотой кадра: {@code complete=false} — CONNECTED, но какой-то список
     * не пришёл или вызов по агенту упал; монитор показывает что есть, а архив/восстановление
     * считают состояние хоста неизвестным (design D12).
     */
    public void applyFrame(String id, Long ts,
                           List<WorkspaceInfo> ws, List<AgentInfo> ag,
                           boolean herdrOk, boolean complete) {
        applyFrame(id, null, ts, ws, ag, herdrOk, complete);
    }

    /** Кадр от источника, запущенного с конфигурацией {@code source} (см. {@link FrameApplied}). */
    public void applyFrame(HostDef source, Long ts,
                           List<WorkspaceInfo> ws, List<AgentInfo> ag,
                           boolean herdrOk, boolean complete) {
        applyFrame(source.id(), source, ts, ws, ag, herdrOk, complete);
    }

    private void applyFrame(String id, HostDef source, Long ts,
                            List<WorkspaceInfo> ws, List<AgentInfo> ag,
                            boolean herdrOk, boolean complete) {
        HostState[] cap = new HostState[2];   // [prev, updated] — чтобы шлёт событие вне лока
        hosts.computeIfPresent(id, (k, prev) -> {
            Health h = herdrOk ? Health.CONNECTED : Health.DEGRADED;
            // при DEGRADED сохраняем предыдущий снапшот, не затираем пустотой
            List<WorkspaceInfo> newWs = herdrOk ? ws : prev.workspaces();
            List<AgentInfo> newAg = herdrOk ? ag : prev.agents();
            HostState updated = prev.withFrame(h, ts, newWs, newAg, herdrOk && complete, source);
            emit("host_update", updated);
            cap[0] = prev;
            cap[1] = updated;
            return updated;
        });
        // только CONNECTED-кадры интересны наблюдателям (диффим статусы агентов)
        if (herdrOk && cap[1] != null) {
            frameEvents.fire(new FrameApplied(cap[0], cap[1], source));
        }
    }

    /** Смена health (напр. UNREACHABLE при обрыве ssh). Снапшот сохраняется. */
    public void setHealth(String id, Health health) {
        hosts.computeIfPresent(id, (k, prev) -> {
            if (prev.health() == health) return prev;   // без лишних событий
            HostState updated = prev.withHealth(health);
            emit("host_update", updated);
            return updated;
        });
    }

    /** Удаляем хост из состояния (при DELETE через CRUD). Фронт убирает карточку. */
    public void remove(String id) {
        if (hosts.remove(id) != null) {
            emit("host_remove", Map.of("id", id));
        }
    }

    /**
     * Квота подписки Claude. Свойство аккаунта, а не хоста, поэтому лежит рядом с
     * картой хостов, а не в ней. volatile: пишет планировщик, читают HTTP-треды.
     */
    private volatile ClaudeUsage claudeUsage = ClaudeUsage.none();

    /**
     * Последнее показание КАЖДОГО источника. Держим их порознь: под {@code auto}
     * работают два источника с разным темпом, и если хранить одно значение, они
     * перебивали бы друг друга туда-обратно на каждом тике.
     */
    private final EnumMap<UsageSource, ClaudeUsage> bySource = new EnumMap<>(UsageSource.class);

    /**
     * Применяем свежий снапшот квоты от одного из источников и публикуем победителя.
     *
     * <p>Побеждает НАИБОЛЕЕ СВЕЖЕЕ НАБЛЮДЕНИЕ, а не «pull всегда важнее»: pull ходит по
     * интервалу, поэтому показание statusline вполне может быть новее. Сравниваем по тому
     * же {@code capturedAt}, который видит оператор в гейдже.
     *
     * <p>Неизменившийся победитель НЕ рассылается (спека: «Unchanged data») — источники
     * тикают чаще, чем двигаются цифры, а тик без изменений не должен ни будить клиентов,
     * ни двигать sequence.
     */
    public synchronized void updateClaudeUsage(ClaudeUsage usage) {
        if (usage == null) return;
        bySource.put(usage.source(), usage);

        ClaudeUsage winner = withCarriedModels(pickWinner());
        if (winner == null || winner.equals(claudeUsage)) return;
        claudeUsage = winner;
        emit("claude_usage", winner);
    }

    /**
     * Помодельные окна едут ОТДЕЛЬНО от победителя по свежести.
     *
     * <p>Их отдаёт только аккаунт-API, а statusline обновляется на каждое движение цифр и
     * потому почти всегда свежее пятиминутного опроса. Если бы {@code models} ехали
     * вместе с победителем, строка модели мигала бы: несколько секунд раз в пять минут.
     *
     * <p>Окна 5h/7d, {@code source} и {@code capturedAt} при этом НЕ трогаются — они
     * по-прежнему принадлежат победителю, и метка источника в UI продолжает означать
     * ровно то, что означала. Устаревшее показание аккаунт-API моделей не даёт: если
     * pull сломался, разбивка исчезает вместе с ним, а не застывает навсегда.
     */
    private ClaudeUsage withCarriedModels(ClaudeUsage winner) {
        if (winner == null || !winner.models().isEmpty()) return winner;
        ClaudeUsage account = bySource.get(UsageSource.ACCOUNT_API);
        if (account == null || account == winner) return winner;
        if (account.state() != ClaudeUsage.State.OK || account.models().isEmpty()) return winner;
        return winner.withModels(account.models());
    }

    /** Показание с самым поздним временем наблюдения; без времени — заведомо слабее. */
    private ClaudeUsage pickWinner() {
        ClaudeUsage best = null;
        for (Entry<UsageSource, ClaudeUsage> e : bySource.entrySet()) {
            ClaudeUsage candidate = e.getValue();
            if (best == null) {
                best = candidate;
                continue;
            }
            Long a = candidate.capturedAt();
            Long b = best.capturedAt();
            if (a == null) continue;                 // «показаний не было» не может победить
            if (b == null || a > b) best = candidate;
        }
        return best;
    }

    /** Текущая квота — для REST и Snapshot API (для тех, кто не держит SSE). */
    public ClaudeUsage claudeUsage() {
        return claudeUsage;
    }

    /** Полный снапшот для только что подключившегося SSE-клиента. */
    /** Состояние одного хоста; null — хост не зарегистрирован. */
    public HostState get(String id) {
        return hosts.get(id);
    }

    public List<HostState> snapshot() {
        return List.copyOf(hosts.values());
    }

    /** Поток событий для SSE. */
    public Multi<StreamEvent> events() {
        return bus;
    }

    /** Текущее значение монотонного счётчика состояния (для Snapshot API / ETag). */
    public long sequence() {
        return sequence.get();
    }

    private void emit(String type, Object data) {
        // любая мутация состояния = новый sequence (даже если SSE-подписчик упадёт ниже)
        sequence.incrementAndGet();
        // страховка: проблема любого SSE-подписчика не должна проникать в цикл опроса
        try {
            bus.onNext(new StreamEvent(type, data));
        } catch (Exception e) {
            log.warn("SSE emit dropped ({}): {}", type, e.toString());
        }
    }
}
