package org.lab.extmem;

/** Счётчики реальных файловых операций, общие для читателей и писателей. */
final class IoStats {

    long reads;
    long writes;
    long bytesRead;
    long bytesWritten;

    void addRead(long bytes) {
        reads++;
        bytesRead += bytes;
    }

    void addWrite(long bytes) {
        writes++;
        bytesWritten += bytes;
    }
}
