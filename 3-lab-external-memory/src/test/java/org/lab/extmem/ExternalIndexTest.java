package org.lab.extmem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalIndexTest {

    @TempDir
    Path dir;

    @Test
    void findsEveryKeyAndRejectsMissingOnes() throws IOException {
        int n = 10_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        for (int i = 0; i < n; i++) {
            keys[i] = RecordKeys.key(i);
            values[i] = i;
        }
        PairSorter.sort(keys, values, 0, n);
        Path file = writeSorted("sorted.bin", keys, values);
        Path indexFile = dir.resolve("sorted.idx");
        ExternalIndex.build(file, indexFile, 64);

        try (ExternalIndex index = ExternalIndex.open(file, indexFile)) {
            long[] out = new long[1];
            for (int i = 0; i < n; i++) {
                assertTrue(index.find(keys[i], out), "missing key " + i);
                assertEquals(values[i], out[0]);
            }
            for (int i = n; i < n + 1_000; i++) {
                assertFalse(index.find(RecordKeys.key(i), out), "unexpected hit for " + i);
            }
        }
    }

    @Test
    void worksAtBlockBoundaries() throws IOException {
        for (int n : new int[]{1, 63, 64, 65, 127, 128, 129}) {
            long[] keys = new long[n];
            long[] values = new long[n];
            for (int i = 0; i < n; i++) {
                keys[i] = i;
                values[i] = i * 10L;
            }
            Path file = writeSorted("sorted-" + n + ".bin", keys, values);
            Path indexFile = dir.resolve("sorted-" + n + ".idx");
            ExternalIndex.build(file, indexFile, 64);

            try (ExternalIndex index = ExternalIndex.open(file, indexFile)) {
                long[] out = new long[1];
                for (int i : new int[]{0, n / 2, n - 1}) {
                    assertTrue(index.find(i, out), "n=" + n + " key=" + i);
                    assertEquals(i * 10L, out[0]);
                }
                assertFalse(index.find(-1, out));
                assertFalse(index.find(n, out));
            }
        }
    }

    @Test
    void scanReturnsRangeInOrder() throws IOException {
        int n = 1_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        for (int i = 0; i < n; i++) {
            keys[i] = i * 2L;
            values[i] = i;
        }
        Path file = writeSorted("sorted.bin", keys, values);
        Path indexFile = dir.resolve("sorted.idx");
        ExternalIndex.build(file, indexFile, 32);

        try (ExternalIndex index = ExternalIndex.open(file, indexFile)) {
            List<long[]> seen = new ArrayList<>();
            int count = index.scan(keys[400] - 1, 50, (key, value) -> seen.add(new long[]{key, value}));

            assertEquals(50, count);
            assertEquals(keys[400], seen.get(0)[0]);
            for (int i = 0; i < seen.size(); i++) {
                assertEquals(keys[400 + i], seen.get(i)[0]);
                assertEquals(values[400 + i], seen.get(i)[1]);
            }
        }
    }

    @Test
    void handlesDuplicateKeys() throws IOException {
        long[] keys = {1, 1, 1, 2, 2, 3, 3, 3, 3};
        long[] values = {10, 11, 12, 13, 14, 15, 16, 17, 18};
        Path file = writeSorted("sorted.bin", keys, values);
        Path indexFile = dir.resolve("sorted.idx");
        ExternalIndex.build(file, indexFile, 2);

        try (ExternalIndex index = ExternalIndex.open(file, indexFile)) {
            long[] out = new long[1];
            assertTrue(index.find(1, out));
            assertTrue(out[0] >= 10 && out[0] <= 12, "value " + out[0] + " does not belong to key 1");
            assertTrue(index.find(3, out));
            assertTrue(out[0] >= 15 && out[0] <= 18);
            assertFalse(index.find(4, out));

            List<Long> scanned = new ArrayList<>();
            int count = index.scan(1, 100, (key, value) -> scanned.add(value));
            assertEquals(9, count);
            assertEquals(List.of(10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L), scanned);
        }
    }

    @Test
    void emptyFileHasNoKeys() throws IOException {
        Path file = dir.resolve("empty.bin");
        Files.createFile(file);
        Path indexFile = dir.resolve("empty.idx");
        ExternalIndex.build(file, indexFile, 16);

        try (ExternalIndex index = ExternalIndex.open(file, indexFile)) {
            assertFalse(index.find(0, new long[1]));
            assertEquals(0, index.scan(0, 10, (key, value) -> {
            }));
        }
    }

    @Test
    void indexAndNaiveSearchAgree() throws IOException {
        int n = 20_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        Random random = new Random(11);
        long key = 0;
        for (int i = 0; i < n; i++) {
            key += 1 + random.nextInt(5);
            keys[i] = key;
            values[i] = random.nextLong();
        }
        Path file = writeSorted("sorted.bin", keys, values);
        Path indexFile = dir.resolve("sorted.idx");
        ExternalIndex.build(file, indexFile, 100);

        try (ExternalIndex index = ExternalIndex.open(file, indexFile);
             NaiveFileIndex naive = NaiveFileIndex.open(file)) {
            long[] indexed = new long[1];
            long[] linear = new long[1];
            for (int probe = 0; probe < 5_000; probe++) {
                long target = random.nextLong(key + 10);
                boolean a = index.find(target, indexed);
                boolean b = naive.find(target, linear);
                assertEquals(b, a, "different result for " + target);
                if (a) {
                    assertEquals(linear[0], indexed[0]);
                }
            }
        }
    }

    @Test
    void inMemoryAndIndexedSearchAgree() throws IOException {
        int n = 5_000;
        long[] keys = new long[n];
        long[] values = new long[n];
        for (int i = 0; i < n; i++) {
            keys[i] = RecordKeys.key(i);
            values[i] = i;
        }
        PairSorter.sort(keys, values, 0, n);
        Path file = writeSorted("sorted.bin", keys, values);
        Path indexFile = dir.resolve("sorted.idx");
        ExternalIndex.build(file, indexFile, 128);

        try (ExternalIndex index = ExternalIndex.open(file, indexFile);
             InMemoryIndex memory = InMemoryIndex.load(file)) {
            long[] a = new long[1];
            long[] b = new long[1];
            Random random = new Random(12);
            for (int probe = 0; probe < 2_000; probe++) {
                long target = RecordKeys.key(random.nextInt(n + 1_000));
                a[0] = -1;
                b[0] = -1;
                boolean inMemory = memory.find(target, a);
                boolean indexed = index.find(target, b);
                assertEquals(inMemory, indexed, "key " + target);
                if (inMemory) {
                    assertEquals(a[0], b[0]);
                }
            }
        }
    }

    private Path writeSorted(String name, long[] keys, long[] values) throws IOException {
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

    @Test
    void rejectsTruncatedFile() throws IOException {
        Path file = dir.resolve("broken.bin");
        Files.write(file, new byte[20]);
        assertThrows(IOException.class,
                () -> ExternalIndex.build(file, dir.resolve("broken.idx"), 16));
    }

    @Test
    void rejectsIndexBuiltForAnotherFile() throws IOException {
        Path first = writeSorted("first.bin", new long[]{1, 2, 3}, new long[]{1, 2, 3});
        Path indexFile = dir.resolve("first.idx");
        ExternalIndex.build(first, indexFile, 2);

        Path second = writeSorted("second.bin", new long[]{1, 2}, new long[]{1, 2});
        assertThrows(IOException.class, () -> ExternalIndex.open(second, indexFile));
    }
}
