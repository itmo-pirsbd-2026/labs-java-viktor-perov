package org.lab.extmem;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Оптимизированная сортировка: {@link java.nio.channels.FileChannel} с
 * большими буферами, k-путевое слияние через min-heap и опциональный
 * replacement selection.
 *
 * <p>Слияние занимает около {@code fanIn * ioBufferBytes}; генерация серий —
 * {@code memoryBudgetBytes} (с replacement selection меньше: нужен ещё массив
 * индексов кучи).
 */
public final class ExternalMergeSorter implements ExternalSorter {

    /** 16 байт записи плюс 8 байт индекса кучи в replacement selection. */
    private static final int SELECTION_BYTES_PER_RECORD = 24;

    @Override
    public SortStats sort(Path input, Path output, SortConfig config) throws IOException {
        long startedAt = System.nanoTime();
        long recordCount = NaiveExternalSorter.checkInput(input);
        IoStats stats = new IoStats();
        long[] tempPeak = {0};

        Path tempDir = Files.createTempDirectory(
                output.toAbsolutePath().getParent(), ".extsort-");
        List<Path> runs;
        int passes;
        try {
            runs = generateRuns(input, tempDir, config, stats, tempPeak);
            passes = mergeRuns(runs, output, tempDir, config, stats, tempPeak);
        } finally {
            NaiveExternalSorter.deleteRecursively(tempDir);
        }

        return new SortStats(recordCount, runs.size(), passes,
                stats.bytesRead, stats.bytesWritten, stats.reads, stats.writes,
                tempPeak[0], System.nanoTime() - startedAt);
    }

    private List<Path> generateRuns(Path input, Path tempDir, SortConfig config,
                                    IoStats stats, long[] peak) throws IOException {
        return switch (config.runStrategy()) {
            case IN_MEMORY_SORT -> generateSortedRuns(input, tempDir, config, stats, peak);
            case REPLACEMENT_SELECTION -> generateSelectedRuns(input, tempDir, config, stats, peak);
        };
    }

    /** Прочитать кусок, отсортировать целиком, записать серию. */
    private List<Path> generateSortedRuns(Path input, Path tempDir, SortConfig config,
                                          IoStats stats, long[] peak) throws IOException {
        int capacity = config.recordsPerRunBuffer();
        long[] keys = new long[capacity];
        long[] values = new long[capacity];
        List<Path> runs = new ArrayList<>();
        long liveBytes = 0;

        try (RecordReader reader = new RecordReader(input, config.ioBufferBytes(), stats)) {
            while (true) {
                int count = 0;
                while (count < capacity && reader.advance()) {
                    keys[count] = reader.key();
                    values[count] = reader.value();
                    count++;
                }
                if (count == 0) {
                    break;
                }
                PairSorter.sort(keys, values, 0, count);
                runs.add(writeSingleRun(tempDir, runs.size(), keys, values, count, config, stats));
                liveBytes += (long) count * SortConfig.RECORD_BYTES;
                peak[0] = Math.max(peak[0], liveBytes);
                if (count < capacity) {
                    break;
                }
            }
        }
        return runs;
    }

    /**
     * Replacement selection: min-heap на весь буфер, из которого выдаётся
     * минимум. Запись, оказавшаяся меньше последней выданной, откладывается
     * в следующую серию. На случайных данных это даёт серии около 2 * буфер.
     */
    private List<Path> generateSelectedRuns(Path input, Path tempDir, SortConfig config,
                                            IoStats stats, long[] peak) throws IOException {
        int capacity = (int) Math.max(1, Math.min(Integer.MAX_VALUE - 8,
                config.memoryBudgetBytes() / SELECTION_BYTES_PER_RECORD));
        long[] keys = new long[capacity];
        long[] values = new long[capacity];
        int[] heap = new int[capacity];
        int[] nextRun = new int[capacity];
        List<Path> runs = new ArrayList<>();
        long liveBytes = 0;

        try (RecordReader reader = new RecordReader(input, config.ioBufferBytes(), stats)) {
            int count = 0;
            while (count < capacity && reader.advance()) {
                keys[count] = reader.key();
                values[count] = reader.value();
                count++;
            }
            if (count == 0) {
                return runs;
            }
            if (count < capacity) {
                // Данные целиком помещаются в буфер — куча не нужна.
                PairSorter.sort(keys, values, 0, count);
                runs.add(writeSingleRun(tempDir, 0, keys, values, count, config, stats));
                peak[0] = Math.max(peak[0], (long) count * SortConfig.RECORD_BYTES);
                return runs;
            }

            for (int i = 0; i < capacity; i++) {
                heap[i] = i;
            }
            heapify(heap, capacity, keys, values);

            int heapSize = capacity;
            int nextRunCount = 0;
            long lastKey = Long.MIN_VALUE;
            long lastValue = Long.MIN_VALUE;
            boolean first = true;

            while (heapSize > 0) {
                Path run = tempDir.resolve("run-" + runs.size() + ".bin");
                long runRecords = 0;
                try (RecordWriter writer = new RecordWriter(run, config.ioBufferBytes(), stats)) {
                    while (heapSize > 0) {
                        int position = heap[0];
                        if (first || compare(keys[position], values[position], lastKey, lastValue) >= 0) {
                            writer.write(keys[position], values[position]);
                            lastKey = keys[position];
                            lastValue = values[position];
                            first = false;
                            runRecords++;
                            if (reader.advance()) {
                                keys[position] = reader.key();
                                values[position] = reader.value();
                            } else {
                                heapSize--;
                                heap[0] = heap[heapSize];
                            }
                        } else {
                            nextRun[nextRunCount++] = position;
                            heapSize--;
                            heap[0] = heap[heapSize];
                        }
                        if (heapSize > 0) {
                            siftDown(heap, heapSize, 0, keys, values);
                        }
                    }
                }
                runs.add(run);
                liveBytes += runRecords * SortConfig.RECORD_BYTES;
                peak[0] = Math.max(peak[0], liveBytes);

                if (nextRunCount == 0) {
                    break;
                }
                // Отложенные записи становятся кучей следующей серии.
                System.arraycopy(nextRun, 0, heap, 0, nextRunCount);
                heapSize = nextRunCount;
                nextRunCount = 0;
                heapify(heap, heapSize, keys, values);
                lastKey = Long.MIN_VALUE;
                lastValue = Long.MIN_VALUE;
                first = true;
            }
        }
        return runs;
    }

    private Path writeSingleRun(Path tempDir, int index, long[] keys, long[] values, int count,
                                SortConfig config, IoStats stats) throws IOException {
        Path run = tempDir.resolve("run-" + index + ".bin");
        writeRun(run, keys, values, count, config, stats);
        return run;
    }

    private void writeRun(Path run, long[] keys, long[] values, int count,
                          SortConfig config, IoStats stats) throws IOException {
        try (RecordWriter writer = new RecordWriter(run, config.ioBufferBytes(), stats)) {
            for (int i = 0; i < count; i++) {
                writer.write(keys[i], values[i]);
            }
        }
    }

    private int mergeRuns(List<Path> runs, Path output, Path tempDir,
                          SortConfig config, IoStats stats, long[] peak) throws IOException {
        int passes = 0;
        List<Path> current = runs;
        int fanIn = config.fanIn();

        while (current.size() > 1) {
            boolean finalPass = current.size() <= fanIn;
            long remainingBytes = sumSizes(current);
            long nextBytes = 0;
            List<Path> next = new ArrayList<>();

            for (int from = 0; from < current.size(); from += fanIn) {
                int to = Math.min(from + fanIn, current.size());
                List<Path> group = new ArrayList<>(current.subList(from, to));
                if (group.size() == 1) {
                    // Одиночная серия переходит в следующий проход как есть.
                    next.add(group.get(0));
                    continue;
                }
                long groupBytes = sumSizes(group);
                Path target = finalPass
                        ? output
                        : tempDir.resolve("merge-" + passes + "-" + (from / fanIn) + ".bin");
                mergeGroup(group, target, config, stats);
                long targetBytes = finalPass ? 0 : Files.size(target);
                // Во время слияния живы оставшиеся входы, готовые выходы
                // прохода и дописываемый файл.
                peak[0] = Math.max(peak[0], remainingBytes + nextBytes + targetBytes);
                for (Path run : group) {
                    Files.deleteIfExists(run);
                }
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

    /** Слить группу серий в один файл через min-heap курсоров. */
    private void mergeGroup(List<Path> group, Path target, SortConfig config, IoStats stats) throws IOException {
        List<RunCursor> cursors = new ArrayList<>(group.size());
        List<RunCursor> active = new ArrayList<>(group.size());
        try {
            for (Path run : group) {
                RunCursor cursor = new RunCursor(run, config.ioBufferBytes(), stats);
                cursors.add(cursor);
                // Курсор начинает с пустого состояния: первая запись читается
                // явно, иначе в слияние попал бы фиктивный (0, 0).
                if (cursor.advance()) {
                    active.add(cursor);
                }
            }
            int[] heap = new int[active.size()];
            for (int i = 0; i < heap.length; i++) {
                heap[i] = i;
            }
            int heapSize = heap.length;
            for (int i = heapSize / 2 - 1; i >= 0; i--) {
                siftDown(heap, heapSize, i, active);
            }

            try (RecordWriter writer = new RecordWriter(target, config.ioBufferBytes(), stats)) {
                while (heapSize > 0) {
                    RunCursor cursor = active.get(heap[0]);
                    writer.write(cursor.key, cursor.value);
                    if (cursor.advance()) {
                        siftDown(heap, heapSize, 0, active);
                    } else {
                        heapSize--;
                        heap[0] = heap[heapSize];
                        if (heapSize > 0) {
                            siftDown(heap, heapSize, 0, active);
                        }
                    }
                }
            }
        } finally {
            for (RunCursor cursor : cursors) {
                cursor.close();
            }
        }
    }

    private static void siftDown(int[] heap, int size, int root, List<RunCursor> cursors) {
        int current = root;
        while (true) {
            int left = 2 * current + 1;
            if (left >= size) {
                return;
            }
            int smallest = left;
            int right = left + 1;
            if (right < size && less(heap[right], heap[left], cursors)) {
                smallest = right;
            }
            if (less(heap[current], heap[smallest], cursors)) {
                return;
            }
            int tmp = heap[current];
            heap[current] = heap[smallest];
            heap[smallest] = tmp;
            current = smallest;
        }
    }

    /** Сравнение курсоров: ключ, затем значение, затем номер серии. */
    private static boolean less(int leftId, int rightId, List<RunCursor> cursors) {
        if (leftId == rightId) {
            return false;
        }
        RunCursor left = cursors.get(leftId);
        RunCursor right = cursors.get(rightId);
        int cmp = compare(left.key, left.value, right.key, right.value);
        return cmp != 0 ? cmp < 0 : leftId < rightId;
    }

    private static void siftDown(int[] heap, int size, int root, long[] keys, long[] values) {
        int current = root;
        while (true) {
            int left = 2 * current + 1;
            if (left >= size) {
                return;
            }
            int smallest = left;
            int right = left + 1;
            if (right < size && compare(keys[heap[right]], values[heap[right]],
                    keys[heap[left]], values[heap[left]]) < 0) {
                smallest = right;
            }
            if (compare(keys[heap[current]], values[heap[current]],
                    keys[heap[smallest]], values[heap[smallest]]) <= 0) {
                return;
            }
            int tmp = heap[current];
            heap[current] = heap[smallest];
            heap[smallest] = tmp;
            current = smallest;
        }
    }

    private static void heapify(int[] heap, int size, long[] keys, long[] values) {
        for (int i = size / 2 - 1; i >= 0; i--) {
            siftDown(heap, size, i, keys, values);
        }
    }

    private static int compare(long keyA, long valueA, long keyB, long valueB) {
        return RecordOrder.compare(keyA, valueA, keyB, valueB);
    }

    private static long sumSizes(List<Path> paths) throws IOException {
        long total = 0;
        for (Path path : paths) {
            total += Files.size(path);
        }
        return total;
    }

    /** Курсор по одной серии: текущая запись и большой буфер чтения. */
    private static final class RunCursor implements Closeable {

        private final RecordReader reader;
        long key;
        long value;

        RunCursor(Path path, int bufferBytes, IoStats stats) throws IOException {
            this.reader = new RecordReader(path, bufferBytes, stats);
        }

        boolean advance() throws IOException {
            if (!reader.advance()) {
                return false;
            }
            key = reader.key();
            value = reader.value();
            return true;
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }
}
