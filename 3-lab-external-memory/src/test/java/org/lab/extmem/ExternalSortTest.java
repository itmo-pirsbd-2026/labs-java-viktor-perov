package org.lab.extmem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalSortTest {

    @TempDir
    Path dir;

    @Test
    void sortsRandomDataWithDuplicates() throws IOException {
        long[] keys = new long[50_000];
        long[] values = new long[keys.length];
        Random random = new Random(1);
        for (int i = 0; i < keys.length; i++) {
            keys[i] = random.nextInt(1_000);
            values[i] = random.nextInt(1_000_000);
        }
        Path input = write("input.bin", keys, values);
        Path output = dir.resolve("sorted.bin");

        SortConfig config = new SortConfig(4096, 3, 1024, RunStrategy.IN_MEMORY_SORT);
        SortStats stats = new ExternalMergeSorter().sort(input, output, config);

        assertEquals(keys.length, stats.records());
        assertTrue(stats.runs() > 1, "test must exercise several runs");
        assertSortedLikeReference(input, output);
    }

    @Test
    void sortsManyRunsWithNarrowFanIn() throws IOException {
        long[] keys = new long[200_000];
        long[] values = new long[keys.length];
        Random random = new Random(2);
        for (int i = 0; i < keys.length; i++) {
            keys[i] = random.nextLong();
            values[i] = i;
        }
        Path input = write("input.bin", keys, values);
        Path output = dir.resolve("sorted.bin");

        SortConfig config = new SortConfig(8192, 4, 2048, RunStrategy.IN_MEMORY_SORT);
        SortStats stats = new ExternalMergeSorter().sort(input, output, config);

        assertTrue(stats.runs() >= 300, "expected hundreds of runs, got " + stats.runs());
        assertTrue(stats.mergePasses() >= 3);
        assertSortedLikeReference(input, output);
    }

    @Test
    void handlesEmptyInput() throws IOException {
        Path input = dir.resolve("empty.bin");
        Files.createFile(input);
        Path output = dir.resolve("sorted.bin");

        SortStats stats = new ExternalMergeSorter().sort(input, output, SortConfig.defaults());

        assertEquals(0, stats.records());
        assertEquals(0, stats.runs());
        assertEquals(0, Files.size(output));
    }

    @Test
    void handlesSingleRecord() throws IOException {
        Path input = write("input.bin", new long[]{42}, new long[]{7});
        Path output = dir.resolve("sorted.bin");

        SortStats stats = new ExternalMergeSorter().sort(input, output, SortConfig.defaults());

        assertEquals(1, stats.records());
        assertSortedLikeReference(input, output);
    }

    @Test
    void keepsAlreadySortedInput() throws IOException {
        int n = 10_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        for (int i = 0; i < n; i++) {
            keys[i] = i;
            values[i] = i;
        }
        Path input = write("input.bin", keys, values);
        Path output = dir.resolve("sorted.bin");

        new ExternalMergeSorter().sort(input, output,
                new SortConfig(2048, 2, 512, RunStrategy.IN_MEMORY_SORT));

        assertSortedLikeReference(input, output);
    }

    @Test
    void sortsReverseInput() throws IOException {
        int n = 10_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        for (int i = 0; i < n; i++) {
            keys[i] = n - 1 - i;
            values[i] = i;
        }
        Path input = write("input.bin", keys, values);
        Path output = dir.resolve("sorted.bin");

        new ExternalMergeSorter().sort(input, output,
                new SortConfig(2048, 2, 512, RunStrategy.IN_MEMORY_SORT));

        assertSortedLikeReference(input, output);
    }

    @Test
    void replacementSelectionProducesFewerRuns() throws IOException {
        int n = 150_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        Random random = new Random(3);
        for (int i = 0; i < n; i++) {
            keys[i] = random.nextLong();
            values[i] = i;
        }
        Path input = write("input.bin", keys, values);
        Path sorted = dir.resolve("sorted-sort.bin");
        Path selected = dir.resolve("sorted-selection.bin");

        SortConfig base = new SortConfig(8192, 32, 1024, RunStrategy.IN_MEMORY_SORT);
        SortStats withSort = new ExternalMergeSorter().sort(input, sorted, base);
        SortStats withSelection = new ExternalMergeSorter().sort(input, selected,
                base.withRunStrategy(RunStrategy.REPLACEMENT_SELECTION));

        assertTrue(withSelection.runs() < withSort.runs(),
                "selection runs=" + withSelection.runs() + ", sort runs=" + withSort.runs());
        // Replacement selection даёт серии примерно вдвое длиннее буфера, но
        // на запись ему нужно 24 байта (запись плюс индекс кучи), поэтому при
        // равном бюджете памяти серий всё же заметно меньше, но не вдвое.
        assertTrue(withSelection.runs() < withSort.runs() * 0.85,
                "expected fewer runs, got sort=" + withSort.runs()
                        + " selection=" + withSelection.runs());
        assertSortedLikeReference(input, selected);
    }

    @Test
    void replacementSelectionSortsCorrectlyWithTinyBuffer() throws IOException {
        long[] keys = new long[20_000];
        long[] values = new long[keys.length];
        Random random = new Random(4);
        for (int i = 0; i < keys.length; i++) {
            keys[i] = random.nextInt(100);
            values[i] = i;
        }
        Path input = write("input.bin", keys, values);
        Path output = dir.resolve("sorted.bin");

        SortStats stats = new ExternalMergeSorter().sort(input, output,
                new SortConfig(512, 2, 256, RunStrategy.REPLACEMENT_SELECTION));

        assertTrue(stats.runs() > 1);
        assertSortedLikeReference(input, output);
    }

    @Test
    void naiveAndOptimizedProduceIdenticalFiles() throws IOException {
        long[] keys = new long[30_000];
        long[] values = new long[keys.length];
        Random random = new Random(5);
        for (int i = 0; i < keys.length; i++) {
            keys[i] = random.nextInt(50_000);
            values[i] = random.nextLong();
        }
        Path input = write("input.bin", keys, values);
        Path naive = dir.resolve("naive.bin");
        Path optimized = dir.resolve("optimized.bin");

        SortConfig config = new SortConfig(2048, 4, 512, RunStrategy.IN_MEMORY_SORT);
        new NaiveExternalSorter().sort(input, naive, config);
        new ExternalMergeSorter().sort(input, optimized, config);

        assertArrayEquals(Files.readAllBytes(naive), Files.readAllBytes(optimized));
    }

    @Test
    void rejectsTruncatedInput() throws IOException {
        Path input = dir.resolve("broken.bin");
        Files.write(input, new byte[20]);
        Path output = dir.resolve("sorted.bin");

        assertThrows(IOException.class,
                () -> new ExternalMergeSorter().sort(input, output, SortConfig.defaults()));
    }

    @Test
    void fanInLargerThanRunCountWorks() throws IOException {
        long[] keys = new long[1_000];
        long[] values = new long[keys.length];
        Random random = new Random(6);
        for (int i = 0; i < keys.length; i++) {
            keys[i] = random.nextLong();
            values[i] = i;
        }
        Path input = write("input.bin", keys, values);
        Path output = dir.resolve("sorted.bin");

        new ExternalMergeSorter().sort(input, output,
                new SortConfig(1024, 1024, 256, RunStrategy.IN_MEMORY_SORT));

        assertSortedLikeReference(input, output);
    }

    private Path write(String name, long[] keys, long[] values) throws IOException {
        Path path = dir.resolve(name);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                Files.newOutputStream(path), 1 << 16))) {
            for (int i = 0; i < keys.length; i++) {
                out.writeLong(keys[i]);
                out.writeLong(values[i]);
            }
        }
        return path;
    }

    private void assertSortedLikeReference(Path input, Path output) throws IOException {
        long[][] source = readAll(input);
        long[][] expected = referenceSort(source[0], source[1]);
        long[][] actual = readAll(output);
        assertArrayEquals(expected[0], actual[0], "keys differ");
        assertArrayEquals(expected[1], actual[1], "values differ");
    }

    private static long[][] referenceSort(long[] keys, long[] values) {
        Integer[] order = new Integer[keys.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, Comparator
                .<Integer>comparingLong(i -> keys[i])
                .thenComparingLong(i -> values[i]));
        long[] sortedKeys = new long[keys.length];
        long[] sortedValues = new long[keys.length];
        for (int i = 0; i < order.length; i++) {
            sortedKeys[i] = keys[order[i]];
            sortedValues[i] = values[order[i]];
        }
        return new long[][]{sortedKeys, sortedValues};
    }

    private static long[][] readAll(Path path) throws IOException {
        LongList keys = new LongList();
        LongList values = new LongList();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                Files.newInputStream(path), 1 << 16))) {
            while (true) {
                long key;
                try {
                    key = in.readLong();
                } catch (EOFException end) {
                    break;
                }
                keys.add(key);
                values.add(in.readLong());
            }
        }
        return new long[][]{keys.toArray(), values.toArray()};
    }

    private static final class LongList {
        private long[] data = new long[1024];
        private int size;

        void add(long value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = value;
        }

        long[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}
