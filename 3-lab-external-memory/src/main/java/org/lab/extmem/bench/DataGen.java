package org.lab.extmem.bench;

import org.lab.extmem.RecordKeys;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Random;

/**
 * Генератор входных файлов: сырые записи по 16 байт.
 *
 * <p>Шаблоны:
 * <ul>
 *   <li>{@code random} — случайные ключи и значения, дубликаты возможны;</li>
 *   <li>{@code unique} — ключ {@code i * const}, значение {@code i}; ключи
 *       уникальны и разбросаны по всему диапазону, удобно для поиска;</li>
 *   <li>{@code sorted} — ключи по возрастанию (лучший случай для слияния);</li>
 *   <li>{@code reverse} — ключи по убыванию (худший случай по числу серий);</li>
 *   <li>{@code duplicates} — тысяча различных ключей на весь файл.</li>
 * </ul>
 */
public final class DataGen {

    public enum Pattern {
        RANDOM, UNIQUE, SORTED, REVERSE, DUPLICATES
    }

    private DataGen() {
    }

    public static void main(String[] args) throws Exception {
        BenchArgs options = BenchArgs.parse(args);
        Path out = Path.of(options.require("out"));
        long records = options.getLong("records", 1_000_000);
        Pattern pattern = Pattern.valueOf(options.get("pattern", "unique").toUpperCase());
        long seed = options.getLong("seed", 42);

        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        long startedAt = System.nanoTime();
        write(out, records, pattern, seed);
        long elapsed = System.nanoTime() - startedAt;

        System.out.printf(java.util.Locale.ROOT, "RESULT pattern=%s records=%d bytes=%d elapsed_ms=%.1f%n",
                pattern.name().toLowerCase(), records, Files.size(out), elapsed / 1e6);
    }

    public static void write(Path out, long records, Pattern pattern, long seed) throws IOException {
        Random random = new Random(seed);
        try (FileChannel channel = FileChannel.open(out,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.allocate(1 << 20);
            for (long i = 0; i < records; i++) {
                if (buffer.remaining() < 16) {
                    flush(channel, buffer);
                }
                long key;
                long value;
                switch (pattern) {
                    case RANDOM -> {
                        key = random.nextLong();
                        value = random.nextLong();
                    }
                    case UNIQUE -> {
                        key = RecordKeys.key(i);
                        value = i;
                    }
                    case SORTED -> {
                        key = i;
                        value = i;
                    }
                    case REVERSE -> {
                        key = records - 1 - i;
                        value = i;
                    }
                    case DUPLICATES -> {
                        key = random.nextInt(1024);
                        value = i;
                    }
                    default -> throw new IllegalStateException("unknown pattern " + pattern);
                }
                buffer.putLong(key);
                buffer.putLong(value);
            }
            flush(channel, buffer);
        }
    }

    private static void flush(FileChannel channel, ByteBuffer buffer) throws IOException {
        buffer.flip();
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
        buffer.clear();
    }
}
