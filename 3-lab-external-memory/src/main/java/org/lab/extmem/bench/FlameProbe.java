package org.lab.extmem.bench;

import org.lab.extmem.ExternalMergeSorter;
import org.lab.extmem.ExternalSorter;
import org.lab.extmem.IoProfiler;
import org.lab.extmem.NaiveExternalSorter;
import org.lab.extmem.RunStrategy;
import org.lab.extmem.SortConfig;
import org.lab.extmem.SortStats;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Снимает I/O-профиль одного прогона сортировки через {@link IoProfiler}:
 * каждые 1 МБ чтения/записи запоминается стек вызывающего, вес — байты.
 *
 * <p>CPU-профиль снимает не он, а JMH с async-profiler ({@link SortBenchmark}).
 * I/O-профиль нужен отдельно, потому что ожидание диска не попадает в
 * CPU-сэмплы, а нас интересует, куда ушёл объём.
 */
public final class FlameProbe {

    private FlameProbe() {
    }

    public static void main(String[] args) throws Exception {
        BenchArgs options = BenchArgs.parse(args);
        Path input = Path.of(options.require("input"));
        Path output = Path.of(options.require("output"));
        Path ioFolded = Path.of(options.require("io-folded"));
        String impl = options.get("impl", "optimized").toLowerCase();
        long memoryBytes = options.getBytes("memory", 64L << 20);
        int fanIn = options.getInt("fanin", 64);
        int ioBufferBytes = (int) options.getBytes("io", 1L << 20);
        RunStrategy strategy = "selection".equalsIgnoreCase(options.get("strategy", "sort"))
                ? RunStrategy.REPLACEMENT_SELECTION
                : RunStrategy.IN_MEMORY_SORT;

        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        if (ioFolded.getParent() != null) {
            Files.createDirectories(ioFolded.getParent());
        }

        ExternalSorter sorter = "naive".equals(impl) ? new NaiveExternalSorter() : new ExternalMergeSorter();
        SortConfig config = new SortConfig(memoryBytes, fanIn, ioBufferBytes, strategy);

        SortStats stats;
        try {
            IoProfiler.enable();
            stats = sorter.sort(input, output, config);
        } finally {
            IoProfiler.disable();
        }
        IoProfiler.dump(ioFolded);

        System.out.printf(java.util.Locale.ROOT,
                "RESULT impl=%s elapsed_ms=%.1f io_mb=%.1f io_stacks=%d folded=%s%n",
                impl, stats.elapsedNanos() / 1e6,
                IoProfiler.totalBytes() / (double) (1 << 20),
                IoProfiler.sampledStacks(), ioFolded);
    }
}
