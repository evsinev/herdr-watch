package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.source.MachineFiles;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Копии транскриптов Claude Code (design D5 шаг 3, D6 шаг 3, D9, task 4.3). Claude удаляет
 * транскрипты старше {@code cleanupPeriodDays}, и без копии разговор потом не восстановить.
 *
 * <p>Граница доверия: локальное имя файла — только UUID записи herdr-watch, путь проверяется на
 * нахождение внутри каталога копий; путь на машине строится только из проверенного session id
 * ({@link SessionRefs#validId}) и закодированного cwd. Транскрипт агента на машине не удаляется никогда.
 */
@ApplicationScoped
public class TranscriptBackups {

    private static final Pattern RECORD_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    Path dir;

    public TranscriptBackups() {}

    TranscriptBackups(Path dir) {
        this.dir = dir;
    }

    @PostConstruct
    void init() {
        if (dir == null) dir = Path.of(System.getProperty("user.home"), ".config", "herdr-watch", "transcripts");
    }

    /** Копия поддерживается: Claude Code, ссылка-id, проверенный id. */
    public static boolean supports(SessionRecord r) {
        return "claude".equals(r.agentKind()) && "id".equals(r.sessionRefKind())
                && SessionRefs.validId(r.agentSessionId()) && r.cwd() != null;
    }

    /** {@code ~/.claude/projects/<cwd, где каждый не буквенно-цифровой символ → '-'>/<id>.jsonl}. */
    static String claudePath(String cwd, String sessionId) {
        return "~/.claude/projects/" + cwd.replaceAll("[^A-Za-z0-9]", "-") + "/" + sessionId + ".jsonl";
    }

    /** Локальный файл копии записи; путь гарантированно внутри каталога копий. */
    Path backupFile(String recordId) throws IOException {
        if (recordId == null || !RECORD_ID.matcher(recordId).matches()) {
            throw new IOException("unusable record id for a backup file");
        }
        Path base = dir.toAbsolutePath().normalize();
        Path f = base.resolve(recordId + ".jsonl").normalize();
        if (!f.startsWith(base)) throw new IOException("backup path escapes its directory");
        return f;
    }

    /**
     * Снять копию транскрипта с машины. Размер сверяется с исходным; нет файла или не сошлось —
     * IOException, и архив отменяется (неудавшийся запрошенный бэкап всегда отменяет архив).
     *
     * @return имя файла копии для записи
     */
    public String take(HostDef host, SessionRecord r) throws IOException {
        if (!supports(r)) throw new IOException("transcript backup is supported for Claude Code sessions only");
        String src = claudePath(r.cwd(), r.agentSessionId());
        Long size = MachineFiles.size(host, src);
        if (size == null) throw new IOException("transcript not found on " + host.id() + ": " + src);
        Path target = backupFile(r.id());
        long copied = MachineFiles.download(host, src, target);
        if (copied != size) {
            Files.deleteIfExists(target);
            throw new IOException("transcript copy is incomplete (" + copied + " of " + size + " bytes)");
        }
        return target.getFileName().toString();
    }

    /**
     * Перед восстановлением: транскрипт на машине есть — ничего не делаем; нет — возвращаем копию
     * (существующий файл не перезаписывается никогда). Нет ни того, ни другого — IOException.
     */
    public void ensurePresent(HostDef host, SessionRecord r) throws IOException, Missing {
        if (!supports(r)) return;
        String path = claudePath(r.cwd(), r.agentSessionId());
        if (MachineFiles.size(host, path) != null) return;
        if (r.transcriptBackup() == null) {
            throw new Missing("the transcript is gone from " + host.id() + " and there is no backup");
        }
        Path backup = backupFile(r.id());
        if (!Files.isRegularFile(backup)) {
            throw new Missing("the transcript is gone from " + host.id() + " and the backup file is missing");
        }
        MachineFiles.uploadIfAbsent(host, backup, path);
    }

    /** Удалить копию записи (запись удаляют). Транскрипт на машине не трогается. */
    public void delete(SessionRecord r) throws IOException {
        if (r.transcriptBackup() == null) return;
        Files.deleteIfExists(backupFile(r.id()));
    }

    /** Транскрипта нет ни на машине, ни в копиях — восстановление невозможно (422). */
    public static final class Missing extends Exception {
        public Missing(String message) {
            super(message);
        }
    }
}
