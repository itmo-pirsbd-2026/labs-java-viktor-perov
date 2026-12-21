package org.lab.extmem;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Считает обращения к нижележащему потоку. Оборачивается вокруг файлового
 * потока, но под {@code BufferedInputStream}, поэтому видит именно реальные
 * чтения из файла, а не побайтовые вызовы {@code DataInputStream}.
 */
final class CountingInputStream extends FilterInputStream {

    private final IoStats stats;

    CountingInputStream(InputStream in, IoStats stats) {
        super(in);
        this.stats = stats;
    }

    @Override
    public int read() throws IOException {
        int value = super.read();
        if (value >= 0) {
            stats.addRead(1);
            IoProfiler.recordRead(1);
        }
        return value;
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException {
        int read = super.read(bytes, offset, length);
        if (read > 0) {
            stats.addRead(read);
            IoProfiler.recordRead(read);
        }
        return read;
    }
}
