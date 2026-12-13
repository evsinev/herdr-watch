package com.payneteasy.herdrwatch.source;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Единственный помощник для данных внутри shell-строки (design D11): каждое значение — в
 * одинарных кавычках POSIX, {@code '} → {@code '\''}. Значения сессий (cwd, флаги, id) никогда
 * не попадают в shell без него.
 */
public final class Shell {

    private Shell() {}

    public static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /**
     * Путь для удалённого shell: {@code ~/x} раскрывается через {@code $HOME}, остальное — в
     * кавычках (пробелы, {@code ;} и прочее остаются данными).
     */
    public static String remotePath(String path) {
        if (path.startsWith("~/")) return "\"$HOME\"" + quote(path.substring(1));
        return quote(path);
    }

    /** Аргументы → одна shell-строка, каждый аргумент в кавычках. */
    public static String join(List<String> argv) {
        return argv.stream().map(Shell::quote).collect(Collectors.joining(" "));
    }
}
