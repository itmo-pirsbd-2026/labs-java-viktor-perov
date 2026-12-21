package org.lab.extmem.bench;

import java.util.HashMap;
import java.util.Map;

/** Разбор аргументов вида {@code --key=value} для стендов. */
final class BenchArgs {

    private final Map<String, String> values = new HashMap<>();

    static BenchArgs parse(String[] args) {
        BenchArgs parsed = new BenchArgs();
        for (String arg : args) {
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("expected --key=value, got: " + arg);
            }
            int eq = arg.indexOf('=');
            if (eq < 0) {
                parsed.values.put(arg.substring(2), "true");
            } else {
                parsed.values.put(arg.substring(2, eq), arg.substring(eq + 1));
            }
        }
        return parsed;
    }

    String get(String key, String defaultValue) {
        return values.getOrDefault(key, defaultValue);
    }

    String require(String key) {
        String value = values.get(key);
        if (value == null) {
            throw new IllegalArgumentException("missing --" + key);
        }
        return value;
    }

    int getInt(String key, int defaultValue) {
        return Integer.parseInt(get(key, Integer.toString(defaultValue)));
    }

    long getLong(String key, long defaultValue) {
        return Long.parseLong(get(key, Long.toString(defaultValue)));
    }

    boolean getBoolean(String key, boolean defaultValue) {
        return Boolean.parseBoolean(get(key, Boolean.toString(defaultValue)));
    }

    /** Размер с суффиксом {@code k}, {@code m}, {@code g}: например, {@code 32m}. */
    long getBytes(String key, long defaultValue) {
        return parseBytes(get(key, Long.toString(defaultValue)));
    }

    static long parseBytes(String text) {
        String trimmed = text.trim().toLowerCase();
        long multiplier = 1;
        if (trimmed.endsWith("k")) {
            multiplier = 1L << 10;
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        } else if (trimmed.endsWith("m")) {
            multiplier = 1L << 20;
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        } else if (trimmed.endsWith("g")) {
            multiplier = 1L << 30;
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        try {
            return Math.multiplyExact(Long.parseLong(trimmed), multiplier);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("size is too large: " + text, overflow);
        }
    }
}
