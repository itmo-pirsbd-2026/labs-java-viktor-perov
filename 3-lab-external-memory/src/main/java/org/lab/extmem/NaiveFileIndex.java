package org.lab.extmem;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;

/**
 * Бинарный поиск прямо по файлу: на каждом шаге {@code seek} в середину
 * оставшегося диапазона и чтение одной записи.
 *
 * <p>Это нижняя граница для внешней структуры поиска: {@code log2(n)} отдельных
 * позиционных чтений на запрос. При миллионе записей — около 20 чтений по 16
 * байт вместо одного чтения блока.
 */
public final class NaiveFileIndex implements KeyIndex {

    private final RandomAccessFile file;
    private final long recordCount;
    private long reads;
    private long bytesRead;

    private NaiveFileIndex(RandomAccessFile file, long recordCount) {
        this.file = file;
        this.recordCount = recordCount;
    }

    public static NaiveFileIndex open(Path sortedFile) throws IOException {
        long count = NaiveExternalSorter.checkInput(sortedFile);
        return new NaiveFileIndex(new RandomAccessFile(sortedFile.toFile(), "r"), count);
    }

    @Override
    public boolean find(long key, long[] valueHolder) throws IOException {
        long lo = 0;
        long hi = recordCount - 1;
        while (lo <= hi) {
            long mid = (lo + hi) >>> 1;
            file.seek(mid * SortConfig.RECORD_BYTES);
            long probe = file.readLong();
            reads++;
            bytesRead += Long.BYTES;
            if (probe < key) {
                lo = mid + 1;
            } else if (probe > key) {
                hi = mid - 1;
            } else {
                valueHolder[0] = file.readLong();
                reads++;
                bytesRead += Long.BYTES;
                return true;
            }
        }
        return false;
    }

    @Override
    public long reads() {
        return reads;
    }

    @Override
    public long bytesRead() {
        return bytesRead;
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
