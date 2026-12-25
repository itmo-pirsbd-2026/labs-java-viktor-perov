package org.lab.capacity.app;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ограниченный пул platform-потоков для вызовов нативного движка.
 *
 * <p>Размер пула задаёт максимальную параллельность вычислений, размер очереди —
 * допустимый backlog. При переполнении задача отклоняется ({@link
 * OverloadException}), а gRPC-слой отвечает RESOURCE_EXHAUSTED/UNAVAILABLE.
 */
public final class EngineExecutor implements AutoCloseable {

    private final ThreadPoolExecutor executor;
    private final int workers;

    public EngineExecutor(int workers, int queueCapacity) {
        if (workers <= 0 || queueCapacity < 0) {
            throw new IllegalArgumentException("invalid engine executor configuration");
        }
        this.workers = workers;
        AtomicInteger threadIndex = new AtomicInteger();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "capacity-engine-" + threadIndex.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
        BlockingQueue<Runnable> queue = queueCapacity == 0
                ? new SynchronousQueue<>()
                : new ArrayBlockingQueue<>(queueCapacity);
        this.executor = new ThreadPoolExecutor(
                workers,
                workers,
                0L,
                TimeUnit.MILLISECONDS,
                queue,
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
    }

    public <T> CompletableFuture<T> submit(Callable<T> callable) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    future.complete(callable.call());
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException e) {
            boolean shuttingDown = executor.isShutdown();
            future.completeExceptionally(new OverloadException(
                    shuttingDown ? "engine executor is shutting down" : "engine queue is full",
                    shuttingDown));
        }
        return future;
    }

    public int activeCount() {
        return executor.getActiveCount();
    }

    public int queueSize() {
        return executor.getQueue().size();
    }

    public int workers() {
        return workers;
    }

    public void shutdown(long graceMs) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(Math.max(0, graceMs), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        shutdown(0);
    }
}
