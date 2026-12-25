package org.lab.capacity.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class EngineExecutorTest {

    @Test
    void rejectsWhenQueueIsFull() throws Exception {
        EngineExecutor executor = new EngineExecutor(1, 0);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<String> first = executor.submit(() -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return "first";
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));

            CompletableFuture<String> second = executor.submit(() -> "second");
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> second.get(1, TimeUnit.SECONDS));
            assertInstanceOf(OverloadException.class, failure.getCause());

            release.countDown();
            assertEquals("first", first.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.close();
        }
    }
}
