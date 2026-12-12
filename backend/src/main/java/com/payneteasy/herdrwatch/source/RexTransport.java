package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.HostDef;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Байтовый канал до сервера Rex — то, поверх чего идёт WebSocket ({@link WebSocketClient}).
 * Как и {@link SocketDuplex} у herdr, прячет транспорт от протокола:
 * <ul>
 *   <li>local — прямое подключение к unix-сокету сервера Rex;</li>
 *   <li>remote — долгоживущий {@code ssh … exec socat - UNIX-CONNECT:<path>}: stdin/stdout ssh-процесса
 *       становятся потоком удалённого сокета (одно ssh-соединение на хост).</li>
 * </ul>
 */
interface RexTransport extends Closeable {

    InputStream in();

    OutputStream out();

    /** Открыть транспорт для хоста. */
    static RexTransport open(HostDef cfg) throws IOException {
        String path = resolveSocketPath(cfg);
        if (path == null) {
            throw new IOException("no Rex socket path: set socket path for a remote Rex host");
        }
        return cfg.local() ? new Local(path) : new Remote(cfg, path);
    }

    /**
     * Путь к сокету сервера Rex: per-host override → для local дефолт личного сервера Rex
     * на этой ОС. Для remote дефолта нет (null): где слушает Rex на той машине, зависит от
     * режима сервера, поэтому путь задаётся явно.
     */
    static String resolveSocketPath(HostDef cfg) {
        String p = cfg.socketPath();
        if (p != null && !p.isBlank()) return p.trim();
        return cfg.local() ? defaultLocalSocketPath() : null;
    }

    /** Личный сервер Rex: macOS — Application Support, Linux — $XDG_RUNTIME_DIR/rex. */
    static String defaultLocalSocketPath() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) return "~/Library/Application Support/rex/server.sock";
        String xdg = System.getenv("XDG_RUNTIME_DIR");
        if (xdg != null && !xdg.isBlank()) return xdg.trim() + "/rex/server.sock";
        return "/run/rex/server.sock";
    }

    /** local: unix-сокет. Чтение и запись — из разных потоков, поэтому без Channels.newInputStream. */
    final class Local implements RexTransport {
        private final SocketChannel ch;
        private final InputStream in;
        private final OutputStream out;

        Local(String path) throws IOException {
            String expanded = path.startsWith("~/") ? System.getProperty("user.home") + path.substring(1) : path;
            ch = SocketChannel.open(StandardProtocolFamily.UNIX);
            try {
                ch.connect(UnixDomainSocketAddress.of(Path.of(expanded)));
            } catch (IOException e) {
                ch.close();
                throw e;
            }
            // Channels.newInputStream/newOutputStream делят blockingLock канала: заблокированное
            // чтение подвесило бы запись. Свои обёртки зовут read/write канала напрямую —
            // SocketChannel допускает одного читателя и одного писателя одновременно.
            in = new BufferedInputStream(new InputStream() {
                @Override public int read() throws IOException {
                    byte[] one = new byte[1];
                    int n = read(one, 0, 1);
                    return n < 0 ? -1 : one[0] & 0xFF;
                }
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    if (len == 0) return 0;
                    return ch.read(ByteBuffer.wrap(b, off, len));
                }
            }, 64 * 1024);
            out = new BufferedOutputStream(new OutputStream() {
                @Override public void write(int b) throws IOException {
                    write(new byte[] {(byte) b}, 0, 1);
                }
                @Override public void write(byte[] b, int off, int len) throws IOException {
                    ByteBuffer buf = ByteBuffer.wrap(b, off, len);
                    while (buf.hasRemaining()) ch.write(buf);
                }
            }, 16 * 1024);
        }

        @Override public InputStream in() { return in; }
        @Override public OutputStream out() { return out; }
        @Override public void close() throws IOException { ch.close(); }
    }

    /** remote: ssh + socat; stdin/stdout процесса = поток удалённого unix-сокета Rex. */
    final class Remote implements RexTransport {
        private final Process proc;
        private final InputStream in;

        Remote(HostDef cfg, String path) throws IOException {
            List<String> cmd = new ArrayList<>();
            cmd.add("ssh");
            cmd.addAll(SshSource.sshBaseOpts());
            String extra = cfg.sshExtraOpts();
            if (extra != null && !extra.isBlank()) {
                for (String tok : extra.trim().split("\\s+")) if (!tok.isBlank()) cmd.add(tok);
            }
            cmd.add(cfg.host());
            cmd.add("exec socat - UNIX-CONNECT:" + remoteShellPath(path));
            proc = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            in = new BufferedInputStream(proc.getInputStream(), 64 * 1024);
        }

        /** Путь для удалённого shell: ~ раскрываем через $HOME, остальное в одинарных кавычках (пробелы). */
        static String remoteShellPath(String path) {
            if (path.startsWith("~/")) return "\"$HOME\"" + singleQuote(path.substring(1));
            return singleQuote(path);
        }

        private static String singleQuote(String s) {
            return "'" + s.replace("'", "'\\''") + "'";
        }

        @Override public InputStream in() { return in; }
        @Override public OutputStream out() { return proc.getOutputStream(); }
        @Override public void close() { proc.destroyForcibly(); }
    }
}
