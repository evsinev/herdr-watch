package com.payneteasy.herdrwatch.sessions;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Записи сессий в {@code ~/.config/herdr-watch/sessions.json} (design D9): в памяти, файл
 * переписывается атомарно (временный файл + rename) только когда запись изменилась — не на каждый
 * кадр. Без БД: сотни-тысячи мелких записей, один писатель, и native-сборка не страдает.
 */
@ApplicationScoped
public class SessionRecordStore {

    private static final Logger log = LoggerFactory.getLogger(SessionRecordStore.class);

    /** JSON-снимок файла. */
    public record StateFile(int version, List<SessionRecord> sessions) {}

    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private Path file;
    private final Map<String, SessionRecord> byId = new LinkedHashMap<>();
    private final Map<SessionKey, String> idByKey = new HashMap<>();

    public SessionRecordStore() {}

    /** Для тестов: явный файл. */
    public SessionRecordStore(Path file) {
        this.file = file;
        load();
    }

    @PostConstruct
    void init() {
        if (file != null) return;
        file = Path.of(System.getProperty("user.home"), ".config", "herdr-watch", "sessions.json");
        load();
        log.info("session records: {} in {}", byId.size(), file);
    }

    public synchronized List<SessionRecord> all() {
        return new ArrayList<>(byId.values());
    }

    public synchronized Optional<SessionRecord> get(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public synchronized Optional<SessionRecord> find(SessionKey key) {
        String id = idByKey.get(key);
        return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
    }

    /** Сохранить (создать или заменить) и записать файл, если запись изменилась. */
    public synchronized SessionRecord save(SessionRecord r) {
        SessionRecord old = byId.get(r.id());
        if (r.equals(old)) return r;
        if (old != null && !old.key().equals(r.key())) idByKey.remove(old.key());
        byId.put(r.id(), r);
        idByKey.put(r.key(), r.id());
        try {
            persist();
        } catch (RuntimeException e) {
            // память не должна опережать диск: иначе повтор той же записи — no-op, и после
            // рестарта изменение молча пропадает (флаги, правка PATCH)
            idByKey.remove(r.key());
            if (old != null) {
                byId.put(old.id(), old);
                idByKey.put(old.key(), old.id());
            } else {
                byId.remove(r.id());
            }
            throw e;
        }
        return r;
    }

    /**
     * Атомарно прочитать-изменить-записать запись разговора: {@code f} получает текущую запись
     * (или null) и возвращает новую (или null — ничего не делать). Регистратор кадров и фоновый
     * захват флагов пишут одну запись — без этого один затирал бы другого.
     */
    public synchronized SessionRecord compute(SessionKey key, java.util.function.UnaryOperator<SessionRecord> f) {
        String id = idByKey.get(key);
        SessionRecord cur = id == null ? null : byId.get(id);
        SessionRecord next = f.apply(cur);
        return next == null ? cur : save(next);
    }

    /** То же по id записи; нет записи — пусто. */
    public synchronized Optional<SessionRecord> update(String id, java.util.function.UnaryOperator<SessionRecord> f) {
        SessionRecord cur = byId.get(id);
        if (cur == null) return Optional.empty();
        SessionRecord next = f.apply(cur);
        return Optional.of(next == null ? cur : save(next));
    }

    public synchronized boolean delete(String id) {
        SessionRecord r = byId.remove(id);
        if (r == null) return false;
        idByKey.remove(r.key());
        try {
            persist();
        } catch (RuntimeException e) {
            byId.put(r.id(), r);
            idByKey.put(r.key(), r.id());
            throw e;
        }
        return true;
    }

    private void load() {
        if (!Files.exists(file)) return;
        try {
            StateFile sf = mapper.readValue(file.toFile(), StateFile.class);
            if (sf.sessions() == null) return;
            for (SessionRecord r : sf.sessions()) {
                if (r == null || r.id() == null || r.agentSessionId() == null) continue;
                byId.put(r.id(), r);
                idByKey.put(r.key(), r.id());
            }
        } catch (IOException e) {
            // не затираем непрочитанный файл пустым: откладываем его рядом и начинаем заново
            Path aside = file.resolveSibling(file.getFileName() + ".unreadable");
            log.error("failed to read session records {} ({}); moving it to {}", file, e.toString(), aside);
            try {
                Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveFailed) {
                log.error("cannot move {} aside: {}", file, moveFailed.toString());
            }
        }
    }

    private void persist() {
        try {
            Path dir = file.getParent();
            if (dir != null) Files.createDirectories(dir);
            List<SessionRecord> list = new ArrayList<>(byId.values());
            list.sort(Comparator.comparingLong(SessionRecord::firstSeenAt).thenComparing(SessionRecord::id));
            Path tmp = Files.createTempFile(dir, "sessions", ".json.tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), new StateFile(1, list));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.error("failed to write session records {}: {}", file, e.toString());
            throw new RuntimeException("Could not persist session records", e);
        }
    }
}
