package org.lab.extmem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IoProfilerTest {

    @TempDir
    Path dir;

    @Test
    void separatesReadsAndWritesAndWritesFoldedStacks() throws IOException {
        Path file = dir.resolve("data.bin");
        Path folded = dir.resolve("io.folded");
        byte[] megabyte = new byte[1 << 20];
        IoStats stats = new IoStats();

        IoProfiler.enable();
        try {
            try (CountingOutputStream out = new CountingOutputStream(Files.newOutputStream(file), stats)) {
                out.write(megabyte, 0, megabyte.length);
            }
            try (CountingInputStream in = new CountingInputStream(Files.newInputStream(file), stats)) {
                int read = in.read(megabyte, 0, megabyte.length);
                assertEquals(megabyte.length, read);
            }
        } finally {
            IoProfiler.disable();
        }
        IoProfiler.dump(folded);

        String text = Files.readString(folded);
        assertTrue(text.contains("CountingOutputStream.write"), text);
        assertTrue(text.contains("CountingInputStream.read"), text);
        long total = 0;
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                total += Long.parseLong(line.substring(line.lastIndexOf(' ') + 1));
            }
        }
        assertEquals(2L << 20, total);
    }
}
