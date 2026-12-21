package org.lab.extmem.bench;

import org.lab.extmem.ExternalIndex;
import org.lab.extmem.ExternalMergeSorter;
import org.lab.extmem.InMemoryIndex;
import org.lab.extmem.KeyIndex;
import org.lab.extmem.NaiveFileIndex;
import org.lab.extmem.RecordKeys;
import org.lab.extmem.SortConfig;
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
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * JMH-бенчмарк поиска по одному и тому же отсортированному файлу из миллиона
 * записей (16 МБ): память, бинарный поиск по файлу, разреженный индекс блоков
 * по 4 КБ (256 записей) — лучший размер блока по результатам стенда.
 *
 * <p>Файл создаётся в @Setup(Level.Trial) во временном каталоге, поэтому
 * подготовка не входит в замер. Каждый поток ходит по своей перестановке
 * ключей, чтобы не делить счётчик.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class SearchBenchmark {

    private static final int RECORDS = 1 << 20;

    @Param({"MEMORY", "NAIVE", "INDEX"})
    public String impl;

    private Path directory;
    private KeyIndex index;
    long[] keys;

    @Setup(Level.Trial)
    public void setUp() throws Exception {
        directory = Files.createTempDirectory("extmem-jmh-");
        Path unsorted = directory.resolve("input.bin");
        Path sorted = directory.resolve("sorted.bin");
        Path indexFile = directory.resolve("sorted.idx");

        DataGen.write(unsorted, RECORDS, DataGen.Pattern.UNIQUE, 42);
        new ExternalMergeSorter().sort(unsorted, sorted, SortConfig.defaults());

        index = switch (impl) {
            case "MEMORY" -> InMemoryIndex.load(sorted);
            case "NAIVE" -> NaiveFileIndex.open(sorted);
            case "INDEX" -> {
                ExternalIndex.build(sorted, indexFile, 256);
                yield ExternalIndex.open(sorted, indexFile);
            }
            default -> throw new IllegalArgumentException("unknown impl: " + impl);
        };

        keys = new long[RECORDS];
        for (int i = 0; i < RECORDS; i++) {
            keys[i] = RecordKeys.key(i);
        }
        Random random = new Random(7);
        for (int i = RECORDS - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            long tmp = keys[i];
            keys[i] = keys[j];
            keys[j] = tmp;
        }
    }

    @Benchmark
    public boolean pointLookup(QueryState query) throws Exception {
        return index.find(query.keys[query.cursor++ & query.mask], query.out);
    }

    @TearDown(Level.Trial)
    public void tearDown() throws Exception {
        if (index != null) {
            index.close();
        }
        if (directory != null && Files.exists(directory)) {
            try (Stream<Path> walk = Files.walk(directory)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception ignored) {
                        // временный каталог
                    }
                });
            }
        }
    }

    @State(Scope.Thread)
    public static class QueryState {

        long[] keys;
        long[] out = new long[1];
        int cursor;
        int mask;

        @Setup(Level.Trial)
        public void setUp(SearchBenchmark benchmark) {
            keys = benchmark.keys;
            mask = keys.length - 1;
        }
    }
}
