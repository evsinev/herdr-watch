package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MachineFilesTest {

    static final HostDef LOCAL = new HostDef("local", "local", "herdr", 2, 5, true, null, true, DataSource.SOCKET, null);

    @TempDir Path dir;

    /** Удалённый скрипт публикации, выполненный локальным sh; stdin — содержимое копии. */
    Process runUploadScript(Path target) throws IOException {
        return new ProcessBuilder("sh", "-c", MachineFiles.uploadScript(target.toString()))
                .redirectErrorStream(true).start();
    }

    @Test
    void remotePublishCreatesTheFileWhenAbsent() throws Exception {
        Path target = dir.resolve("a dir; x").resolve("t.jsonl");   // пробел и ; — данные
        Process p = runUploadScript(target);
        try (OutputStream in = p.getOutputStream()) {
            in.write("backup\n".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(0, p.waitFor());
        assertEquals("backup\n", Files.readString(target));
        try (var s = Files.list(target.getParent())) {
            assertEquals(1, s.count(), "временный файл убран");
        }
    }

    @Test
    void remotePublishNeverReplacesAFileThatAppearedDuringTheCopy() throws Exception {
        Path target = dir.resolve("t.jsonl");
        Process p = runUploadScript(target);
        try (OutputStream in = p.getOutputStream()) {
            in.write("old backup ".getBytes(StandardCharsets.UTF_8));
            in.flush();
            // ждём, пока скрипт прошёл начальную проверку и пишет копию (временный файл уже есть)
            for (int i = 0; i < 200 && !tempExists(); i++) Thread.sleep(10);
            assertTrue(tempExists(), "скрипт начал копирование");
            // пока копия ещё пишется, на машине появился настоящий транскрипт
            Files.writeString(target, "fresh transcript\n");
            in.write("tail\n".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(3, p.waitFor(), "цель уже есть — отказ, не замена");
        assertEquals("fresh transcript\n", Files.readString(target));
        try (var s = Files.list(dir)) {
            assertEquals(1, s.count(), "временный файл убран");
        }
    }

    @Test
    void remotePublishRefusesAnExistingFileUpFront() throws Exception {
        Path target = dir.resolve("t.jsonl");
        Files.writeString(target, "keep\n");
        Process p = runUploadScript(target);
        p.getOutputStream().close();
        assertEquals(3, p.waitFor());
        assertEquals("keep\n", Files.readString(target));
    }

    boolean tempExists() throws IOException {
        try (var st = Files.list(dir)) {
            return st.anyMatch(f -> f.getFileName().toString().contains(".hw-tmp."));
        }
    }

    @Test
    void localPublishNeverReplacesAFileThatAppearedDuringTheCopy() throws Exception {
        Path src = Files.writeString(dir.resolve("src"), "old backup\n");
        Path target = dir.resolve("race").resolve("t.jsonl");
        assertThrows(IOException.class, () -> MachineFiles.uploadIfAbsent(LOCAL, src, target.toString(),
                () -> {
                    try {
                        Files.writeString(target, "fresh transcript\n");   // появился после проверки
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }));
        assertEquals("fresh transcript\n", Files.readString(target));
    }

    @Test
    void localPublishNeverReplaces() throws Exception {
        Path src = Files.writeString(dir.resolve("src"), "backup\n");
        Path target = dir.resolve("sub").resolve("t.jsonl");
        MachineFiles.uploadIfAbsent(LOCAL, src, target.toString());
        assertEquals("backup\n", Files.readString(target));
        Files.writeString(target, "fresh\n");
        assertThrows(IOException.class, () -> MachineFiles.uploadIfAbsent(LOCAL, src, target.toString()));
        assertEquals("fresh\n", Files.readString(target));
        try (var s = Files.list(target.getParent())) {
            assertTrue(s.allMatch(f -> f.getFileName().toString().equals("t.jsonl")), "временных файлов нет");
        }
    }
}
