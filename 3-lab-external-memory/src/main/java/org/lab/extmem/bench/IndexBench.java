package org.lab.extmem.bench;

import org.lab.extmem.ExternalIndex;
import org.lab.extmem.InMemoryIndex;
import org.lab.extmem.KeyIndex;
import org.lab.extmem.NaiveFileIndex;
import org.lab.extmem.RecordKeys;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

/**
 * Стенд поиска по отсортированному файлу.
 *
 * <p>Сравниваются три структуры: весь файл в памяти, бинарный поиск прямо по
 * файлу и разреженный индекс блоков. Запросы: половина существующих ключей,
 * половина заведомо отсутствующих. Ожидаемые значения известны, поэтому стенд
 * заодно проверяет корректность: {@code value} должно совпасть с индексом
 * ключа.
 */
public final class IndexBench {

    public static void main(String[] args) throws Exception {
        BenchArgs options = BenchArgs.parse(args);
        Path sortedFile = Path.of(options.require("sorted"));
        String impl = options.get("impl", "index").toLowerCase();
        long blockBytes = options.getBytes("block", 64L << 10);
        int queries = options.getInt("queries", 200_000);
        int warmup = options.getInt("warmup", 1);
        int repeats = options.getInt("repeats", 3);
        long seed = options.getLong("seed", 42);
        String pattern = options.get("pattern", "unique").toLowerCase();
        boolean rebuild = options.getBoolean("rebuild", false);

        long recordCount = Files.size(sortedFile) / 16;
        if (recordCount == 0) {
            throw new IllegalArgumentException("sorted file is empty: " + sortedFile);
        }
        int blockRecords = (int) Math.max(1, blockBytes / 16);

        Path indexFile = Path.of(sortedFile + ".idx");
        if ("index".equals(impl)) {
            boolean build = rebuild || !Files.exists(indexFile);
            if (!build) {
                // Переиспользовать индекс можно только с тем же размером блока,
                // иначе подпись block_kb в результате будет врать.
                try (ExternalIndex existing = ExternalIndex.open(sortedFile, indexFile)) {
                    build = existing.blockRecords() != blockRecords;
                } catch (Exception mismatched) {
                    build = true;
                }
            }
            if (build) {
                long startedAt = System.nanoTime();
                ExternalIndex.build(sortedFile, indexFile, blockRecords);
                System.out.printf(java.util.Locale.ROOT,
                        "BUILD block_kb=%d entries=%d elapsed_ms=%.1f%n",
                        blockBytes / 1024, (recordCount + blockRecords - 1) / blockRecords,
                        (System.nanoTime() - startedAt) / 1e6);
            }
        }

        long[] queryKeys = new long[queries];
        long[] expectedValues = new long[queries];
        boolean[] hits = new boolean[queries];
        generateQueries(queryKeys, expectedValues, hits, recordCount, pattern, new Random(seed));

        try (KeyIndex index = open(impl, sortedFile, indexFile, blockRecords)) {
            long[] valueHolder = new long[1];
            // Прогрев: страницы файла и ветки бинарного поиска попадают в кэш.
            for (int round = 0; round < warmup; round++) {
                runQueries(index, queryKeys, expectedValues, hits, valueHolder, null);
            }

            long[] samples = new long[queries];
            for (int repeat = 0; repeat < repeats; repeat++) {
                long readsBefore = index.reads();
                long bytesBefore = index.bytesRead();
                long startedAt = System.nanoTime();
                int failures = runQueries(index, queryKeys, expectedValues, hits, valueHolder, samples);
                long elapsed = System.nanoTime() - startedAt;

                long[] sorted = samples.clone();
                Arrays.sort(sorted);
                long p50 = sorted[(int) (queries * 0.50)];
                long p99 = sorted[(int) Math.min(queries - 1, queries * 0.99)];
                long reads = index.reads() - readsBefore;
                long bytes = index.bytesRead() - bytesBefore;

                System.out.printf(java.util.Locale.ROOT, "RESULT impl=%s block_kb=%d queries=%d repeat=%d "
                                + "ns_per_op=%.1f p50_ns=%d p99_ns=%d reads_per_op=%.3f "
                                + "bytes_per_op=%.1f hit_rate=%.3f failures=%d%n",
                        impl, blockBytes / 1024, queries, repeat, elapsed / (double) queries,
                        p50, p99, reads / (double) queries, bytes / (double) queries,
                        hits.length == 0 ? 0 : countHits(hits) / (double) queries, failures);
            }
        }
    }

    private static KeyIndex open(String impl, Path sortedFile, Path indexFile, int blockRecords)
            throws Exception {
        return switch (impl) {
            case "memory" -> InMemoryIndex.load(sortedFile);
            case "naive" -> NaiveFileIndex.open(sortedFile);
            case "index" -> ExternalIndex.open(sortedFile, indexFile);
            default -> throw new IllegalArgumentException("unknown impl: " + impl);
        };
    }

    private static int runQueries(KeyIndex index, long[] keys, long[] expected, boolean[] hits,
                                  long[] valueHolder, long[] samples) throws Exception {
        int failures = 0;
        for (int i = 0; i < keys.length; i++) {
            long startedAt = samples == null ? 0 : System.nanoTime();
            boolean found = index.find(keys[i], valueHolder);
            if (samples != null) {
                samples[i] = System.nanoTime() - startedAt;
            }
            if (hits[i]) {
                if (!found || valueHolder[0] != expected[i]) {
                    failures++;
                }
            } else if (found) {
                failures++;
            }
        }
        return failures;
    }

    private static void generateQueries(long[] keys, long[] expected, boolean[] hits,
                                        long recordCount, String pattern, Random random) {
        for (int i = 0; i < keys.length; i++) {
            boolean hit = (i & 1) == 0;
            long index = hit
                    ? random.nextLong(recordCount)
                    : recordCount + random.nextLong(recordCount);
            keys[i] = switch (pattern) {
                case "unique" -> RecordKeys.key(index);
                case "sorted" -> index;
                default -> throw new IllegalArgumentException("queries need unique or sorted data, got " + pattern);
            };
            expected[i] = hit ? index : -1;
            hits[i] = hit;
        }
    }

    private static int countHits(boolean[] hits) {
        int count = 0;
        for (boolean hit : hits) {
            if (hit) {
                count++;
            }
        }
        return count;
    }
}
