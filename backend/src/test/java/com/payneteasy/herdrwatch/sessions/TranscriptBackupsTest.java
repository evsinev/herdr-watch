package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Локальный хост — эта машина: тесты работают в изолированном user.home (target/test-home). */
class TranscriptBackupsTest {

    static final HostDef LOCAL = new HostDef("local", "local", "herdr", 2, 5, true, null, true, DataSource.SOCKET, null);

    @TempDir Path backups;

    static String home() {
        return System.getProperty("user.home");
    }

    SessionRecord record(String cwd) {
        return new SessionRecord.Builder().id(UUID.randomUUID().toString())
                .key(new SessionKey("local", "claude", "id", UUID.randomUUID().toString()))
                .cwd(cwd).state(State.ACTIVE).build();
    }

    Path transcriptOf(SessionRecord r) {
        return Path.of(home(), ".claude", "projects", r.cwd().replaceAll("[^A-Za-z0-9]", "-"), r.agentSessionId() + ".jsonl");
    }

    @Test
    void claudePathEncodesEveryNonAlphanumericCharacter() {
        // как живые каталоги: /Users/esinev/.config/rex → -Users-esinev--config-rex
        assertEquals("~/.claude/projects/-Users-esinev--config-rex/abc.jsonl",
                TranscriptBackups.claudePath("/Users/esinev/.config/rex", "abc"));
        assertEquals("~/.claude/projects/-Users-esinev-svn-cosign-poc/abc.jsonl",
                TranscriptBackups.claudePath("/Users/esinev/svn/cosign_poc", "abc"));
    }

    @Test
    void backupFileStaysInsideItsDirectory() throws Exception {
        TranscriptBackups t = new TranscriptBackups(backups);
        assertTrue(t.backupFile("1a2b-3c").startsWith(backups));
        assertThrows(IOException.class, () -> t.backupFile("../../outside"));
        assertThrows(IOException.class, () -> t.backupFile("a/b"));
        assertThrows(IOException.class, () -> t.backupFile(null));
    }

    @Test
    void takesAVerifiedCopyAndPutsItBackOnlyWhenMissing() throws Exception {
        TranscriptBackups t = new TranscriptBackups(backups);
        SessionRecord r = record("/tmp/hw repo " + UUID.randomUUID());
        Path transcript = transcriptOf(r);
        Files.createDirectories(transcript.getParent());
        Files.writeString(transcript, "{\"type\":\"user\",\"text\":\"marker\"}\n");

        String name = t.take(LOCAL, r);
        assertEquals(r.id() + ".jsonl", name);
        assertEquals(Files.readString(transcript), Files.readString(backups.resolve(name)));

        SessionRecord withBackup = r.toBuilder().transcriptBackup(name).build();
        Files.writeString(transcript, "newer content\n");
        t.ensurePresent(LOCAL, withBackup);
        assertEquals("newer content\n", Files.readString(transcript), "существующий транскрипт не перезаписывается");

        Files.delete(transcript);   // «Claude удалил по cleanupPeriodDays»
        t.ensurePresent(LOCAL, withBackup);
        assertTrue(Files.readString(transcript).contains("marker"), "копия вернулась на место");

        t.delete(withBackup);
        assertTrue(Files.notExists(backups.resolve(name)));
        assertTrue(Files.exists(transcript), "транскрипт агента на машине не удаляется");
    }

    @Test
    void missingTranscriptCancelsTheBackupAndBlocksRestoreWithoutACopy() {
        TranscriptBackups t = new TranscriptBackups(backups);
        SessionRecord r = record("/tmp/none-" + UUID.randomUUID());
        assertThrows(IOException.class, () -> t.take(LOCAL, r));
        assertThrows(TranscriptBackups.Missing.class, () -> t.ensurePresent(LOCAL, r));
    }

    @Test
    void onlyClaudeSessionsAreBackedUp() {
        SessionRecord codex = new SessionRecord.Builder().id("r").key(new SessionKey("local", "codex", "id", "abc"))
                .cwd("/x").state(State.ACTIVE).build();
        assertTrue(!TranscriptBackups.supports(codex));
    }
}
