package org.lab.extmem.bench;

import org.lab.extmem.ExternalMergeSorter;
import org.lab.extmem.ExternalSorter;
import org.lab.extmem.NaiveExternalSorter;
import org.lab.extmem.RunStrategy;
import org.lab.extmem.SortConfig;
import org.lab.extmem.SortStats;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Стенд одной сортировки: запускает реализацию {@code warmup + repeats} раз
 * и печатает по строке {@code RESULT} на каждый прогон.
 *
 * <p>Внутри одного JVM: так JIT разогревается на первом прогоне, а сами
 * прогоны отличаются только состоянием page cache. Медиану по повторам
 * считает {@code report/summarize_results.py}.
 */
public final class ExternalSortBench {

    private ExternalSortBench() {
    }

    public static void main(String[] args) throws Exception {
        BenchArgs options = BenchArgs.parse(args);
        Path input = Path.of(options.require("input"));
        Path output = Path.of(options.require("output"));
        String impl = options.get("impl", "optimized").toLowerCase();
        long memoryBytes = options.getBytes("memory", 64L << 20);
        int fanIn = options.getInt("fanin", 64);
        int ioBufferBytes = (int) options.getBytes("io", 1L << 20);
        RunStrategy strategy = parseStrategy(options.get("strategy", "sort"));
        int warmup = options.getInt("warmup", 1);
        int repeats = options.getInt("repeats", 3);
        boolean verify = options.getBoolean("verify", true);

        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        long inputBytes = Files.size(input);
        long records = inputBytes / 16;

        ExternalSorter sorter = "naive".equals(impl) ? new NaiveExternalSorter() : new ExternalMergeSorter();
        SortConfig config = new SortConfig(memoryBytes, fanIn, ioBufferBytes, strategy);

        System.out.printf(java.util.Locale.ROOT, "BENCH impl=%s strategy=%s memory_mb=%.1f fanin=%d io_kb=%d input_mb=%.1f records=%d%n",
                impl, strategy.name().toLowerCase(), memoryBytes / (double) (1 << 20), fanIn,
                ioBufferBytes / 1024, inputBytes / (double) (1 << 20), records);

        SortStats last = null;
        for (int run = 0; run < warmup + repeats; run++) {
            boolean measured = run >= warmup;
            SortStats stats = sorter.sort(input, output, config);
            last = stats;
            System.out.printf(java.util.Locale.ROOT, "RESULT impl=%s strategy=%s memory_mb=%.1f fanin=%d io_kb=%d "
                            + "phase=%s repeat=%d records=%d runs=%d passes=%d elapsed_ms=%.2f "
                            + "mb_per_s=%.1f read_mb=%.1f write_mb=%.1f io_reads=%d io_writes=%d "
                            + "temp_peak_mb=%.1f%n",
                    impl, strategy.name().toLowerCase(), memoryBytes / (double) (1 << 20), fanIn,
                    ioBufferBytes / 1024, measured ? "measured" : "warmup", run,
                    stats.records(), stats.runs(), stats.mergePasses(), stats.elapsedNanos() / 1e6,
                    stats.megabytesPerSecond(), stats.bytesRead() / (double) (1 << 20),
                    stats.bytesWritten() / (double) (1 << 20), stats.ioReads(), stats.ioWrites(),
                    stats.tempPeakBytes() / (double) (1 << 20));
        }

        if (verify && last != null) {
            verifySorted(output, last.records());
            System.out.printf(java.util.Locale.ROOT, "VERIFY impl=%s ok records=%d%n", impl, last.records());
        }
    }

    private static RunStrategy parseStrategy(String value) {
        return switch (value.toLowerCase()) {
            case "sort", "in_memory_sort", "memory" -> RunStrategy.IN_MEMORY_SORT;
            case "selection", "replacement_selection" -> RunStrategy.REPLACEMENT_SELECTION;
            default -> throw new IllegalArgumentException("unknown strategy: " + value);
        };
    }

    private static void verifySorted(Path output, long expectedRecords) throws IOException {
        long seen = 0;
        long lastKey = Long.MIN_VALUE;
        long lastValue = Long.MIN_VALUE;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                Files.newInputStream(output), 1 << 16))) {
            while (true) {
                long key;
                try {
                    key = in.readLong();
                } catch (EOFException end) {
                    break;
                }
                long value;
                try {
                    value = in.readLong();
                } catch (EOFException end) {
                    throw new IOException("truncated output record");
                }
                if (seen > 0 && (key < lastKey || (key == lastKey && value < lastValue))) {
                    throw new IOException("output is not sorted at record " + seen);
                }
                lastKey = key;
                lastValue = value;
                seen++;
            }
        }
        if (seen != expectedRecords) {
            throw new IOException("expected " + expectedRecords + " records, output has " + seen);
        }
    }
}
