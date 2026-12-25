package org.lab.capacity.tools;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;

import org.lab.capacity.grpc.CapacityPlannerGrpc;
import org.lab.capacity.grpc.PlanMode;
import org.lab.capacity.grpc.PlanRequest;

/**
 * Нагрузочный gRPC-клиент на виртуальных потоках.
 *
 * <p>К каждой спецификации добавляется уникальный YAML-комментарий, поэтому
 * кэш сервера не срабатывает. Комментарий не влияет на канонический input_hash
 * движка.
 *
 * <pre>
 * LoadClient [host:port] [spec.yaml] [requests] [concurrency]
 * </pre>
 */
public final class LoadClient {

    private LoadClient() {
    }

    public static void main(String[] args) throws Exception {
        String target = args.length > 0 ? args[0] : "127.0.0.1:18080";
        Path specPath = Path.of(args.length > 1 ? args[1] : "examples/capacity-spec.yaml");
        int requests = args.length > 2 ? Integer.parseInt(args[2]) : 1_000;
        int concurrency = args.length > 3 ? Integer.parseInt(args[3]) : 32;
        if (requests <= 0 || concurrency <= 0) {
            throw new IllegalArgumentException("requests and concurrency must be > 0");
        }

        String spec = Files.readString(specPath, StandardCharsets.UTF_8);
        ManagedChannel channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        CapacityPlannerGrpc.CapacityPlannerBlockingStub stub = CapacityPlannerGrpc.newBlockingStub(channel);

        long[] latencies = new long[requests];
        AtomicInteger errors = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(requests);
        Semaphore inFlight = new Semaphore(concurrency);
        long started = System.nanoTime();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                final int index = i;
                executor.submit(() -> {
                    String yaml = spec + "\n# load-" + index + "\n";
                    try {
                        inFlight.acquire();
                        try {
                            long requestStarted = System.nanoTime();
                            stub.withDeadlineAfter(30, TimeUnit.SECONDS).plan(PlanRequest.newBuilder()
                                    .setYamlSpec(yaml)
                                    .setMode(PlanMode.MODE_ANALYTIC)
                                    .setDryRun(true)
                                    .build());
                            latencies[index] = System.nanoTime() - requestStarted;
                        } finally {
                            inFlight.release();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        errors.incrementAndGet();
                    } catch (StatusRuntimeException e) {
                        errors.incrementAndGet();
                    } catch (RuntimeException e) {
                        errors.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }
            done.await();
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
        long elapsedNanos = System.nanoTime() - started;

        Arrays.sort(latencies);
        double rps = requests / (elapsedNanos / 1_000_000_000.0);
        System.out.printf(
                "requests=%d concurrency=%d rps=%.1f p50=%.2fms p95=%.2fms p99=%.2fms errors=%d%n",
                requests, concurrency, rps,
                percentileMs(latencies, 50),
                percentileMs(latencies, 95),
                percentileMs(latencies, 99),
                errors.get());
    }

    private static double percentileMs(long[] sortedNanos, int percentile) {
        if (sortedNanos.length == 0) {
            return 0;
        }
        int index = (int) Math.ceil(percentile / 100.0 * sortedNanos.length) - 1;
        index = Math.max(0, Math.min(sortedNanos.length - 1, index));
        return sortedNanos[index] / 1_000_000.0;
    }
}
