package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.HostDef;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Файлы на машине хоста — для проверки каталога и копий транскриптов (design D5, D6). Локальный
 * хост — это эта машина и этот пользователь (herdr-watch работает от него): Java NIO, без shell.
 * Удалённый — ssh с опциями источника, каждый путь — данные в кавычках ({@link Shell#remotePath}).
 */
public final class MachineFiles {

    private static final long SHORT_TIMEOUT_S = 15;
    private static final long COPY_TIMEOUT_S = 600;

    private MachineFiles() {}

    /** Каталог существует. Не смогли выяснить — IOException (не «нет»). */
    public static boolean isDirectory(HostDef host, String path) throws IOException {
        if (host.local()) return Files.isDirectory(local(path));
        String out = run(host, "p=" + Shell.remotePath(path) + "; if [ -d \"$p\" ]; then echo yes; else echo no; fi",
                SHORT_TIMEOUT_S).trim();
        if (out.equals("yes")) return true;
        if (out.equals("no")) return false;
        throw new IOException("unexpected answer from " + host.id() + ": " + out);
    }

    /** Размер файла в байтах; null — файла нет. */
    public static Long size(HostDef host, String path) throws IOException {
        if (host.local()) {
            Path p = local(path);
            return Files.isRegularFile(p) ? Files.size(p) : null;
        }
        String out = run(host, "p=" + Shell.remotePath(path)
                + "; if [ -f \"$p\" ]; then wc -c < \"$p\"; else echo absent; fi", SHORT_TIMEOUT_S).trim();
        if (out.equals("absent")) return null;
        try {
            return Long.parseLong(out);
        } catch (NumberFormatException e) {
            throw new IOException("unexpected size answer from " + host.id() + ": " + out);
        }
    }

    /** Скопировать файл машины в локальный {@code target} (атомарно: временный файл + rename). */
    public static long download(HostDef host, String path, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".part");
        try {
            if (host.local()) {
                Files.copy(local(path), tmp, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Process p = new ProcessBuilder(SshSource.sshCommand(host, "cat " + Shell.remotePath(path)))
                        .redirectOutput(tmp.toFile())
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                p.getOutputStream().close();
                waitOk(p, COPY_TIMEOUT_S, "copying " + path + " from " + host.id());
            }
            long n = Files.size(tmp);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return n;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Вернуть файл на машину, только если его там нет: существующий — даже появившийся, пока шло
     * копирование, — не перезаписывается. Файл пишется во временный рядом и публикуется жёсткой
     * ссылкой: {@code link(2)} атомарно отказывает, если цель уже есть (rename/mv заменил бы её).
     */
    public static void uploadIfAbsent(HostDef host, Path source, String path) throws IOException {
        uploadIfAbsent(host, source, path, () -> { });
    }

    /** {@code beforePublish} — между записью копии и публикацией (тест гонки). */
    static void uploadIfAbsent(HostDef host, Path source, String path, Runnable beforePublish) throws IOException {
        if (host.local()) {
            Path p = local(path);
            if (Files.exists(p)) throw new IOException(path + " already exists");
            Files.createDirectories(p.getParent());
            Path tmp = Files.createTempFile(p.getParent(), p.getFileName().toString(), ".hw-tmp");
            try {
                Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING);
                beforePublish.run();
                Files.createLink(p, tmp);   // FileAlreadyExistsException, если цель успела появиться
            } catch (java.nio.file.FileAlreadyExistsException e) {
                throw new IOException(path + " already exists", e);
            } finally {
                Files.deleteIfExists(tmp);
            }
            return;
        }
        String line = uploadScript(path);
        Process p = new ProcessBuilder(SshSource.sshCommand(host, line))
                .redirectInput(source.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        waitOk(p, COPY_TIMEOUT_S, "copying " + path + " to " + host.id());
    }

    /** Удалённая публикация без замены: временный файл → {@code ln} (без -f) → убрать временный. */
    static String uploadScript(String path) {
        return "p=" + Shell.remotePath(path) + "; t=\"$p.hw-tmp.$$\"; [ ! -e \"$p\" ] || exit 3; "
                + "mkdir -p \"$(dirname \"$p\")\" && cat > \"$t\" || { rm -f \"$t\"; exit 1; }; "
                + "if ln \"$t\" \"$p\"; then rm -f \"$t\"; exit 0; fi; "
                + "rm -f \"$t\"; [ -e \"$p\" ] && exit 3; exit 1";
    }

    private static Path local(String path) {
        String p = path.startsWith("~/") ? System.getProperty("user.home") + path.substring(1) : path;
        return Path.of(p);
    }

    private static String run(HostDef host, String line, long timeoutS) throws IOException {
        Process p = new ProcessBuilder(SshSource.sshCommand(host, line))
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readNBytes(64 * 1024);
        waitOk(p, timeoutS, line);
        return new String(out, StandardCharsets.UTF_8);
    }

    private static void waitOk(Process p, long timeoutS, String what) throws IOException {
        try {
            if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("timed out: " + what);
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted: " + what, e);
        }
        if (p.exitValue() == 3) throw new IOException("target already exists: " + what);
        if (p.exitValue() != 0) throw new IOException("failed (exit " + p.exitValue() + "): " + what);
    }

    /** Для тестов: что уйдёт в ssh. */
    static List<String> remoteCommand(HostDef host, String line) {
        return SshSource.sshCommand(host, line);
    }

}
