package org.lab.extmem;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * «Сырая» внешняя сортировка: обычное двухпутевое слияние на потоках
 * {@code DataInputStream}/{@code DataOutputStream} с буферами по 8 КБ.
 *
 * <p>Так выглядит первая версия, которую пишут по учебнику: прочитать кусок,
 * отсортировать в памяти, записать серию, затем сливать серии попарно, пока
 * не останется одна. Здесь нет ни k-путевого слияния, ни больших буферов,
 * ни выравнивания числа проходов под размер памяти. Именно эту версию
 * оптимизирует {@link ExternalMergeSorter}.
 */
public final class NaiveExternalSorter implements ExternalSorter {

    private static final int STREAM_BUFFER_BYTES = 8192;

    @Override
    public SortStats sort(Path input, Path output, SortConfig config) throws IOException {
        long startedAt = System.nanoTime();
        long recordCount = checkInput(input);
        IoStats stats = new IoStats();

        Path tempDir = Files.createTempDirectory(
                output.toAbsolutePath().getParent(), ".naive-sort-");
        List<Path> runs = new ArrayList<>();
        long[] tempPeak = {0};
        int passes;
        try {
            tempPeak[0] = generateRuns(input, tempDir, config, stats, runs);
            passes = mergeAll(runs, output, tempDir, stats, tempPeak);
        } finally {
            deleteRecursively(tempDir);
        }

        return new SortStats(recordCount, runs.size(), passes,
                stats.bytesRead, stats.bytesWritten, stats.reads, stats.writes,
                tempPeak[0], System.nanoTime() - startedAt);
    }

    /** Проверить, что вход существует и состоит из целых записей. */
    static long checkInput(Path input) throws IOException {
        long size = Files.size(input);
        if (size % SortConfig.RECORD_BYTES != 0) {
            throw new IOException("input size " + size + " is not a multiple of " + SortConfig.RECORD_BYTES);
        }
        return size / SortConfig.RECORD_BYTES;
    }

    private long generateRuns(Path input, Path tempDir, SortConfig config,
                              IoStats stats, List<Path> runs) throws IOException {
        int capacity = config.recordsPerRunBuffer();
        long[] keys = new long[capacity];
        long[] values = new long[capacity];
        long peak = 0;

        try (DataInputStream in = openInput(input, stats)) {
            boolean exhausted = false;
            while (!exhausted) {
                int count = 0;
                while (count < capacity) {
                    long key;
                    try {
                        key = in.readLong();
                    } catch (EOFException end) {
                        exhausted = true;
                        break;
                    }
                    long value;
                    try {
                        value = in.readLong();
                    } catch (EOFException end) {
                        throw new IOException("truncated record in " + input, end);
                    }
                    keys[count] = key;
                    values[count] = value;
                    count++;
                }
                if (count > 0) {
                    PairSorter.sort(keys, values, 0, count);
                    Path run = tempDir.resolve("run-" + runs.size() + ".bin");
                    writeRun(run, keys, values, count, stats);
                    runs.add(run);
                    peak += (long) count * SortConfig.RECORD_BYTES;
                }
            }
        }
        return peak;
    }

    private void writeRun(Path run, long[] keys, long[] values, int count, IoStats stats) throws IOException {
        try (DataOutputStream out = openOutput(run, stats)) {
            for (int i = 0; i < count; i++) {
                out.writeLong(keys[i]);
                out.writeLong(values[i]);
            }
        }
    }

    private int mergeAll(List<Path> runs, Path output, Path tempDir,
                         IoStats stats, long[] peakHolder) throws IOException {
        int passes = 0;
        List<Path> current = runs;

        while (current.size() > 1) {
            boolean finalPass = current.size() <= 2;
            long remainingBytes = sumSizes(current);
            long nextBytes = 0;
            List<Path> next = new ArrayList<>();
            for (int i = 0; i < current.size(); i += 2) {
                Path left = current.get(i);
                if (i + 1 == current.size()) {
                    // Нечётная серия переходит в следующий проход как есть.
                    next.add(left);
                    continue;
                }
                Path right = current.get(i + 1);
                long groupBytes = Files.size(left) + Files.size(right);
                Path target = finalPass
                        ? output
                        : tempDir.resolve("merge-" + passes + "-" + (i / 2) + ".bin");
                mergePair(left, right, target, stats);
                long targetBytes = finalPass ? 0 : Files.size(target);
                // Во время слияния живы оставшиеся входы, уже готовые выходы
                // прохода и дописываемый файл.
                peakHolder[0] = Math.max(peakHolder[0], remainingBytes + nextBytes + targetBytes);
                Files.deleteIfExists(left);
                Files.deleteIfExists(right);
                remainingBytes -= groupBytes;
                if (!finalPass) {
                    next.add(target);
                    nextBytes += targetBytes;
                }
            }
            current = next;
            passes++;
        }

        if (runs.isEmpty()) {
            Files.write(output, new byte[0]);
        } else if (runs.size() == 1) {
            Files.move(runs.get(0), output, StandardCopyOption.REPLACE_EXISTING);
        }
        return passes;
    }

    private void mergePair(Path left, Path right, Path target, IoStats stats) throws IOException {
        try (RecordStream a = new RecordStream(left, stats);
             RecordStream b = new RecordStream(right, stats);
             DataOutputStream out = openOutput(target, stats)) {
            boolean hasA = a.advance();
            boolean hasB = b.advance();
            while (hasA && hasB) {
                if (compare(a.key, a.value, b.key, b.value) <= 0) {
                    out.writeLong(a.key);
                    out.writeLong(a.value);
                    hasA = a.advance();
                } else {
                    out.writeLong(b.key);
                    out.writeLong(b.value);
                    hasB = b.advance();
                }
            }
            while (hasA) {
                out.writeLong(a.key);
                out.writeLong(a.value);
                hasA = a.advance();
            }
            while (hasB) {
                out.writeLong(b.key);
                out.writeLong(b.value);
                hasB = b.advance();
            }
        }
    }

    private static int compare(long keyA, long valueA, long keyB, long valueB) {
        return RecordOrder.compare(keyA, valueA, keyB, valueB);
    }

    private static DataInputStream openInput(Path path, IoStats stats) throws IOException {
        return new DataInputStream(new BufferedInputStream(
                new CountingInputStream(Files.newInputStream(path), stats), STREAM_BUFFER_BYTES));
    }

    private static DataOutputStream openOutput(Path path, IoStats stats) throws IOException {
        return new DataOutputStream(new BufferedOutputStream(
                new CountingOutputStream(Files.newOutputStream(path), stats), STREAM_BUFFER_BYTES));
    }

    private static long sumSizes(List<Path> paths) throws IOException {
        long total = 0;
        for (Path path : paths) {
            total += Files.size(path);
        }
        return total;
    }

    static void deleteRecursively(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Временный каталог всё равно уйдёт вместе с процессом.
                }
            });
        }
    }

    /** Пара (ключ, значение) с ленивым чтением из потока. */
    private static final class RecordStream implements Closeable {

        private final DataInputStream in;
        long key;
        long value;

        RecordStream(Path path, IoStats stats) throws IOException {
            this.in = openInput(path, stats);
        }

        boolean advance() throws IOException {
            try {
                key = in.readLong();
            } catch (EOFException end) {
                return false;
            }
            try {
                value = in.readLong();
            } catch (EOFException end) {
                throw new IOException("truncated record in run", end);
            }
            return true;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
