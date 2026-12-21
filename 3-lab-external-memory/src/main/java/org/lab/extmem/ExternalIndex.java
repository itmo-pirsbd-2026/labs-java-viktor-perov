package org.lab.extmem;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Разреженный индекс по отсортированному файлу: статический аналог B+-дерева
 * (ISAM). В памяти лежит только верхний уровень — первый ключ каждого блока и
 * его смещение; сами блоки читаются с диска по одному.
 *
 * <p>Поиск: бинарный поиск по разреженным ключам выбирает блок, затем
 * бинарный поиск внутри блока. На запрос приходится одно чтение блока
 * (плюс одно при построении индекса), а не {@code log2(n)} случайных чтений,
 * как при бинарном поиске прямо по файлу.
 *
 * <p>Формат индексного файла: заголовок (magic, version, recordBytes,
 * blockRecords, recordCount, entryCount) и тройки {@code long firstKey,
 * long lastKey, long offset}. Последний ключ нужен, чтобы диапазонное чтение
 * начиналось с первого блока, где ещё могут быть ключи {@code >= fromKey},
 * даже если одинаковый ключ занимает несколько блоков. Верхний уровень при
 * открытии загружается в память: на миллион записей и блок 64 КБ это 245
 * троек, то есть единицы килобайт.
 */
public final class ExternalIndex implements KeyIndex {

    private static final int MAGIC = 0x45584944; // "EXID"
    private static final int VERSION = 1;

    private final FileChannel data;
    private final int blockRecords;
    private final long recordCount;
    private final long[] firstKeys;
    private final long[] lastKeys;
    private final long[] offsets;
    private final ByteBuffer block;

    private long reads;
    private long bytesRead;

    private ExternalIndex(FileChannel data, int blockRecords, long recordCount,
                          long[] firstKeys, long[] lastKeys, long[] offsets) {
        this.data = data;
        this.blockRecords = blockRecords;
        this.recordCount = recordCount;
        this.firstKeys = firstKeys;
        this.lastKeys = lastKeys;
        this.offsets = offsets;
        this.block = ByteBuffer.allocate(blockRecords * SortConfig.RECORD_BYTES);
    }

    /**
     * Построить индекс: прочитать первый и последний ключ каждого блока и
     * записать разреженный уровень на диск. Входной файл обязан быть
     * отсортирован по паре (ключ, значение).
     */
    public static void build(Path sortedFile, Path indexFile, int blockRecords) throws IOException {
        if (blockRecords < 1) {
            throw new IllegalArgumentException("block must contain at least one record: " + blockRecords);
        }
        if ((long) blockRecords * SortConfig.RECORD_BYTES > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("block is too large: " + blockRecords + " records");
        }
        long recordCount = NaiveExternalSorter.checkInput(sortedFile);
        long entryCount = (recordCount + blockRecords - 1) / blockRecords;

        try (FileChannel channel = FileChannel.open(sortedFile, StandardOpenOption.READ);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                     Files.newOutputStream(indexFile), 1 << 16))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(SortConfig.RECORD_BYTES);
            out.writeInt(blockRecords);
            out.writeLong(recordCount);
            out.writeLong(entryCount);

            ByteBuffer one = ByteBuffer.allocate(SortConfig.RECORD_BYTES);
            for (long block = 0; block < entryCount; block++) {
                long offset = block * blockRecords * SortConfig.RECORD_BYTES;
                int countInBlock = (int) Math.min(blockRecords, recordCount - block * blockRecords);
                long lastOffset = offset + (long) (countInBlock - 1) * SortConfig.RECORD_BYTES;
                out.writeLong(readKeyAt(channel, one, offset));
                out.writeLong(readKeyAt(channel, one, lastOffset));
                out.writeLong(offset);
            }
        }
    }

    /** Открыть индекс и загрузить в память его верхний уровень. */
    public static ExternalIndex open(Path sortedFile, Path indexFile) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                Files.newInputStream(indexFile), 1 << 16))) {
            int magic = in.readInt();
            int version = in.readInt();
            int recordBytes = in.readInt();
            int blockRecords = in.readInt();
            long recordCount = in.readLong();
            long entryCount = in.readLong();
            if (magic != MAGIC || version != VERSION) {
                throw new IOException("not an external index: " + indexFile);
            }
            if (recordBytes != SortConfig.RECORD_BYTES) {
                throw new IOException("unexpected record size " + recordBytes);
            }
            if (blockRecords < 1 || (long) blockRecords * SortConfig.RECORD_BYTES > Integer.MAX_VALUE) {
                throw new IOException("corrupted index header: blockRecords=" + blockRecords);
            }
            if (recordCount < 0) {
                throw new IOException("corrupted index header: recordCount=" + recordCount);
            }
            long sortedSize = Files.size(sortedFile);
            if (sortedSize % SortConfig.RECORD_BYTES != 0
                    || sortedSize / SortConfig.RECORD_BYTES != recordCount) {
                throw new IOException("index does not match data file " + sortedFile
                        + ": index has " + recordCount + " records, file has "
                        + sortedSize / SortConfig.RECORD_BYTES);
            }
            long expectedCount = recordCount / blockRecords + (recordCount % blockRecords == 0 ? 0 : 1);
            if (entryCount != expectedCount || entryCount > Integer.MAX_VALUE) {
                throw new IOException("corrupted index header: entries=" + entryCount);
            }
            long[] keys = new long[(int) entryCount];
            long[] lastKeys = new long[(int) entryCount];
            long[] offsets = new long[(int) entryCount];
            for (int i = 0; i < entryCount; i++) {
                keys[i] = in.readLong();
                lastKeys[i] = in.readLong();
                offsets[i] = in.readLong();
                long expectedOffset = (long) i * blockRecords * SortConfig.RECORD_BYTES;
                if (offsets[i] != expectedOffset || lastKeys[i] < keys[i]
                        || (i > 0 && keys[i] < lastKeys[i - 1])) {
                    throw new IOException("corrupted index entry " + i);
                }
            }
            FileChannel channel = FileChannel.open(sortedFile, StandardOpenOption.READ);
            return new ExternalIndex(channel, blockRecords, recordCount, keys, lastKeys, offsets);
        }
    }

    private static long readKeyAt(FileChannel channel, ByteBuffer buffer, long offset) throws IOException {
        buffer.clear();
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, offset + buffer.position());
            if (read < 0) {
                throw new EOFException("sorted file ended while building index at " + offset);
            }
        }
        buffer.flip();
        return buffer.getLong();
    }

    @Override
    public boolean find(long key, long[] valueHolder) throws IOException {
        int blockIndex = findBlock(key);
        if (blockIndex < 0) {
            return false;
        }
        int count = recordsInBlock(blockIndex);
        readBlock(blockIndex, count);

        int lo = 0;
        int hi = count - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long probe = keyAt(mid);
            if (probe < key) {
                lo = mid + 1;
            } else {
                if (probe == key) {
                    found = mid;
                }
                hi = mid - 1;
            }
        }
        if (found < 0) {
            return false;
        }
        valueHolder[0] = valueAt(found);
        return true;
    }

    /**
     * Прочитать записи начиная с {@code fromKey} в порядке сортировки.
     *
     * @return сколько записей отдано
     */
    public int scan(long fromKey, int limit, RecordConsumer consumer) throws IOException {
        if (limit <= 0 || recordCount == 0) {
            return 0;
        }
        int blockIndex = firstBlockTouching(fromKey);
        if (blockIndex >= firstKeys.length) {
            return 0;
        }
        int emitted = 0;
        for (int b = blockIndex; b < firstKeys.length && emitted < limit; b++) {
            int count = recordsInBlock(b);
            readBlock(b, count);
            for (int i = 0; i < count && emitted < limit; i++) {
                long key = keyAt(i);
                if (key >= fromKey) {
                    consumer.accept(key, valueAt(i));
                    emitted++;
                }
            }
        }
        return emitted;
    }

    /**
     * Первый блок, в котором ещё может встретиться ключ {@code >= key}:
     * его последний ключ не меньше {@code key}.
     */
    private int firstBlockTouching(long key) {
        int lo = 0;
        int hi = lastKeys.length - 1;
        int found = lastKeys.length;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lastKeys[mid] >= key) {
                found = mid;
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }
        return found;
    }

    /** Последний блок, первый ключ которого не больше {@code key}. */
    private int findBlock(long key) {
        int lo = 0;
        int hi = firstKeys.length - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (firstKeys[mid] <= key) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }

    private int recordsInBlock(int blockIndex) {
        long start = (long) blockIndex * blockRecords;
        return (int) Math.min(blockRecords, recordCount - start);
    }

    private void readBlock(int blockIndex, int count) throws IOException {
        long offset = offsets[blockIndex];
        int bytes = count * SortConfig.RECORD_BYTES;
        block.clear();
        block.limit(bytes);
        while (block.hasRemaining()) {
            int read = data.read(block, offset + block.position());
            if (read < 0) {
                throw new EOFException("sorted file ended at block " + blockIndex);
            }
            reads++;
            bytesRead += read;
        }
        block.flip();
    }

    private long keyAt(int indexInBlock) {
        return block.getLong(indexInBlock * SortConfig.RECORD_BYTES);
    }

    private long valueAt(int indexInBlock) {
        return block.getLong(indexInBlock * SortConfig.RECORD_BYTES + Long.BYTES);
    }

    /** Сколько записей в блоке (значение из заголовка индексного файла). */
    public int blockRecords() {
        return blockRecords;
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
        data.close();
    }

    /** Получатель записей при последовательном чтении. */
    @FunctionalInterface
    public interface RecordConsumer {
        void accept(long key, long value);
    }
}
