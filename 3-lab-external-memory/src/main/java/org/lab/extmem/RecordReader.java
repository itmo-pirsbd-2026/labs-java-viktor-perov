package org.lab.extmem;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Последовательный читатель записей через {@link FileChannel} и один большой
 * {@link ByteBuffer}. Запись целиком лежит в буфере, поэтому на каждую запись
 * не приходится ни вызова ОС, ни аллокации.
 */
final class RecordReader implements Closeable {

    private final FileChannel channel;
    private final ByteBuffer buffer;
    private final IoStats stats;

    private long key;
    private long value;
    private boolean eof;

    RecordReader(Path path, int bufferBytes, IoStats stats) throws IOException {
        if (bufferBytes < SortConfig.RECORD_BYTES) {
            throw new IllegalArgumentException("buffer is smaller than one record: " + bufferBytes);
        }
        this.channel = FileChannel.open(path, StandardOpenOption.READ);
        this.buffer = ByteBuffer.allocate(bufferBytes);
        this.buffer.limit(0);
        this.stats = stats;
    }

    /** Прочитать следующую запись в поля {@link #key()} и {@link #value()}. */
    boolean advance() throws IOException {
        if (buffer.remaining() < SortConfig.RECORD_BYTES) {
            refill();
            if (buffer.remaining() < SortConfig.RECORD_BYTES) {
                if (buffer.hasRemaining()) {
                    throw new IOException("truncated record: " + buffer.remaining() + " trailing bytes");
                }
                return false;
            }
        }
        key = buffer.getLong();
        value = buffer.getLong();
        return true;
    }

    long key() {
        return key;
    }

    long value() {
        return value;
    }

    private void refill() throws IOException {
        buffer.compact();
        while (buffer.hasRemaining() && !eof) {
            int read = channel.read(buffer);
            if (read < 0) {
                eof = true;
            } else if (read > 0) {
                stats.addRead(read);
                IoProfiler.recordRead(read);
            }
        }
        buffer.flip();
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
