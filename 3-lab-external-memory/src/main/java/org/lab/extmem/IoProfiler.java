package org.lab.extmem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Сэмплирующий профиль файлового I/O: каждые {@code sampleBytes} байт
 * запоминает стек вызывающего и накапливает вес в байтах.
 *
 * <p>Нужен для I/O-флеймграфа: JFR ExecutionSample показывает только CPU, а
 * события {@code jdk.FileRead}/{@code jdk.FileWrite} не несут стеков и
 * порождают миллионы записей при маленьких буферах. Здесь накладные расходы —
 * один {@code volatile}-читатель на вызов I/O и один стек на мегабайт.
 *
 * <p>Профилировщик выключен по умолчанию; включает его только
 * {@code FlameProbe} на время измеряемого прогона.
 */
public final class IoProfiler {

    private static final long SAMPLE_BYTES = 1L << 20;

    private static volatile boolean enabled;
    private static long pendingRead;
    private static long pendingWrite;
    private static long totalBytes;
    private static final Map<String, Long> stacks = new HashMap<>();

    private IoProfiler() {
    }

    public static synchronized void enable() {
        enabled = true;
        pendingRead = 0;
        pendingWrite = 0;
        totalBytes = 0;
        stacks.clear();
    }

    public static synchronized void disable() {
        enabled = false;
    }

    public static void recordRead(long bytes) {
        record(true, bytes);
    }

    public static void recordWrite(long bytes) {
        record(false, bytes);
    }

    /**
     * Учесть {@code bytes} файлового I/O; при накоплении мегабайта снять стек.
     * Накопители чтения и записи раздельные: иначе при чередовании «запись —
     * чтение» порог всегда пересекается на чтении и все байты приписываются
     * ему.
     */
    private static void record(boolean read, long bytes) {
        if (!enabled || bytes <= 0) {
            return;
        }
        String stack;
        long weight;
        synchronized (IoProfiler.class) {
            if (!enabled) {
                return;
            }
            totalBytes += bytes;
            if (read) {
                pendingRead += bytes;
                if (pendingRead < SAMPLE_BYTES) {
                    return;
                }
                weight = pendingRead;
                pendingRead = 0;
            } else {
                pendingWrite += bytes;
                if (pendingWrite < SAMPLE_BYTES) {
                    return;
                }
                weight = pendingWrite;
                pendingWrite = 0;
            }
            stack = captureStack();
        }
        synchronized (IoProfiler.class) {
            stacks.merge(stack, weight, Long::sum);
        }
    }

    public static synchronized long totalBytes() {
        return totalBytes;
    }

    public static synchronized int sampledStacks() {
        return stacks.size();
    }

    /** Записать folded-стеки в порядке от корня к листу, вес — байты. */
    public static synchronized void dump(Path path) throws IOException {
        List<Map.Entry<String, Long>> entries = new ArrayList<>(stacks.entrySet());
        entries.sort(Comparator.comparing(Map.Entry::getKey));
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Long> entry : entries) {
            out.append(entry.getKey()).append(' ').append(entry.getValue()).append('\n');
        }
        Files.writeString(path, out.toString());
    }

    private static String captureStack() {
        StackTraceElement[] frames = Thread.currentThread().getStackTrace();
        StringBuilder out = new StringBuilder();
        for (int i = frames.length - 1; i >= 0; i--) {
            StackTraceElement frame = frames[i];
            // Сам профайлер и сбор стека в флеймграф не нужны; остальное —
            // вызывающие от корня к листу.
            if ("org.lab.extmem.IoProfiler".equals(frame.getClassName())
                    || "java.lang.Thread".equals(frame.getClassName())) {
                continue;
            }
            if (out.length() > 0) {
                out.append(';');
            }
            out.append(frame.getClassName()).append('.').append(frame.getMethodName());
        }
        return out.toString();
    }
}
