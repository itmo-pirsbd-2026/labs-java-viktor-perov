package org.lab.extmem;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Последовательный писатель записей: копит записи в большом буфере и отдаёт их
 * файлу одним {@code write}. Файл создаётся заново.
 */
final class RecordWriter implements Closeable {

    private final FileChannel channel;
    private final ByteBuffer buffer;
    private final IoStats stats;

    RecordWriter(Path path, int bufferBytes, IoStats stats) throws IOException {
        if (bufferBytes < SortConfig.RECORD_BYTES) {
            throw new IllegalArgumentException("buffer is smaller than one record: " + bufferBytes);
        }
        this.channel = FileChannel.open(path,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        this.buffer = ByteBuffer.allocate(bufferBytes);
        this.stats = stats;
    }

    void write(long key, long value) throws IOException {
        if (buffer.remaining() < SortConfig.RECORD_BYTES) {
            flush();
        }
        buffer.putLong(key);
        buffer.putLong(value);
    }

    void flush() throws IOException {
        buffer.flip();
        while (buffer.hasRemaining()) {
            int written = channel.write(buffer);
            stats.addWrite(written);
            IoProfiler.recordWrite(written);
        }
        buffer.clear();
    }

    @Override
    public void close() throws IOException {
        try {
            flush();
        } finally {
            channel.close();
        }
    }
}
