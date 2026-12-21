package org.lab.extmem;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Эталон: весь отсортированный файл загружен в два массива {@code long}.
 *
 * <p>Нужен как верхняя граница: показывает, во что обходится поиску отсутствие
 * внешней памяти. Память — 16 байт на запись плюс заголовки массивов.
 */
public final class InMemoryIndex implements KeyIndex {

    private final long[] keys;
    private final long[] values;

    private InMemoryIndex(long[] keys, long[] values) {
        this.keys = keys;
        this.values = values;
    }

    public static InMemoryIndex load(Path sortedFile) throws IOException {
        long recordCount = NaiveExternalSorter.checkInput(sortedFile);
        if (recordCount > Integer.MAX_VALUE - 8) {
            throw new IOException("file is too large for an in-memory index: " + recordCount + " records");
        }
        long[] keys = new long[(int) recordCount];
        long[] values = new long[(int) recordCount];
        try (RecordReader reader = new RecordReader(sortedFile, 1 << 20, new IoStats())) {
            int position = 0;
            while (reader.advance()) {
                keys[position] = reader.key();
                values[position] = reader.value();
                position++;
            }
            if (position != keys.length) {
                throw new IOException("expected " + keys.length + " records, read " + position);
            }
        }
        return new InMemoryIndex(keys, values);
    }

    @Override
    public boolean find(long key, long[] valueHolder) throws IOException {
        int index = Arrays.binarySearch(keys, key);
        if (index < 0) {
            return false;
        }
        valueHolder[0] = values[index];
        return true;
    }

    @Override
    public long reads() {
        return 0;
    }

    @Override
    public long bytesRead() {
        return 0;
    }

    public int size() {
        return keys.length;
    }
}
