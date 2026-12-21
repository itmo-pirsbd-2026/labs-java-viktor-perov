package org.lab.extmem.bench;

import org.lab.extmem.ExternalMergeSorter;
import org.lab.extmem.ExternalSorter;
import org.lab.extmem.NaiveExternalSorter;
import org.lab.extmem.RunStrategy;
import org.lab.extmem.SortConfig;
import org.lab.extmem.SortStats;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * JMH-бенчмарк одной внешней сортировки в режиме {@link Mode#SingleShotTime}.
 *
 * <p>Нужен как носитель для профайлера: JMH умеет подключать async-profiler
 * ({@code -PjmhProfiler="async:libPath=...;output=collapsed;dir=..."}), а
 * профайлер снимает стек в отдельном форке и складывает их в collapsed-файл.
 *
 * <p>Вход берётся из переменной окружения {@code EXTMEM_INPUT} (по умолчанию
 * {@code report/raw/data/random-64m.bin}), выход пишется в
 * {@code EXTMEM_OUTPUT_DIR}. Профиль покрывает весь форк, включая один
 * прогревочный прогон, поэтому в флеймграфе два одинаковых прохода.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 1)
@Measurement(iterations = 1)
@Fork(1)
@State(Scope.Benchmark)
public class SortBenchmark {

    @Param({"NAIVE", "OPTIMIZED"})
    public String impl;

    private ExternalSorter sorter;
    private SortConfig config;
    private Path input;
    private Path output;

    @Setup(Level.Trial)
    public void setUp() throws IOException {
        String inputPath = System.getenv().getOrDefault(
                "EXTMEM_INPUT", "report/raw/data/random-64m.bin");
        String outputDir = System.getenv().getOrDefault(
                "EXTMEM_OUTPUT_DIR", "report/raw/out");
        input = Path.of(inputPath);
        if (!Files.exists(input)) {
            throw new IllegalStateException("missing input " + input.toAbsolutePath()
                    + "; generate it with DataGen or set EXTMEM_INPUT");
        }
        Path directory = Path.of(outputDir);
        Files.createDirectories(directory);
        output = directory.resolve("sort-" + impl.toLowerCase() + "-jmh.bin");

        sorter = "NAIVE".equals(impl) ? new NaiveExternalSorter() : new ExternalMergeSorter();
        config = new SortConfig(64L << 20, 64, 1 << 20, RunStrategy.IN_MEMORY_SORT);
    }

    @Benchmark
    public long sort() throws IOException {
        SortStats stats = sorter.sort(input, output, config);
        return stats.records();
    }
}
