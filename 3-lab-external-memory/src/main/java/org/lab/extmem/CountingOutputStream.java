package org.lab.extmem;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Считает записи в нижележащий файловый поток. Стоит под
 * {@code BufferedOutputStream}, поэтому видит только реальные вызовы записи.
 */
final class CountingOutputStream extends FilterOutputStream {

    private final IoStats stats;

    CountingOutputStream(OutputStream out, IoStats stats) {
        super(out);
        this.stats = stats;
    }

    @Override
    public void write(int value) throws IOException {
        out.write(value);
        stats.addWrite(1);
        IoProfiler.recordWrite(1);
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
        out.write(bytes, offset, length);
        stats.addWrite(length);
        IoProfiler.recordWrite(length);
    }
}
