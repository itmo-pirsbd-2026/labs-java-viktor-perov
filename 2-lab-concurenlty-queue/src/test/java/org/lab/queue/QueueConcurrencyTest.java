import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.lab.queue.ConcurrentQueue;
import org.lab.queue.LinkedQueue;
import org.lab.queue.LockedQueue;
import org.lab.queue.RingQueue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Стресс-тесты: все реализации проходят одинаковые сценарии. */
class QueueConcurrencyTest {

    private static Stream<Arguments> queues() {
        Supplier<ConcurrentQueue<Integer>> locked = LockedQueue::new;
        Supplier<ConcurrentQueue<Integer>> linked = LinkedQueue::new;
        // Маленькое кольцо: гарантированно переживает много полных/пустых
        // состояний и переиспользование слотов.
        Supplier<ConcurrentQueue<Integer>> ring = () -> new RingQueue<>(1024);
        return Stream.of(
                Arguments.of("locked", locked),
                Arguments.of("linked", linked),
                Arguments.of("ring", ring)
        );
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("queues")
    @Timeout(60)
    @DisplayName("Один производитель и много потребителей: порядок и отсутствие потерь")
    void singleProducerManyConsumersPreservesOrder(
            String name, Supplier<ConcurrentQueue<Integer>> factory) throws Exception {
        final int items = 20_000;
        final int consumers = 4;
        ConcurrentQueue<Integer> queue = factory.get();
        AtomicInteger remaining = new AtomicInteger(items);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(consumers + 1);

        try {
            List<Future<List<Integer>>> consumerFutures = new ArrayList<>();
            for (int c = 0; c < consumers; c++) {
                consumerFutures.add(pool.submit(consumer(queue, remaining, start)));
            }
            Future<?> producer = pool.submit(() -> {
                start.await();
                for (int i = 0; i < items; i++) {
                    final int value = i;
                    while (!queue.offer(value)) {
                        Thread.onSpinWait();
                    }
                }
                return null;
            });

            start.countDown();
            producer.get(30, TimeUnit.SECONDS);

            List<Integer> consumed = new ArrayList<>(items);
            for (Future<List<Integer>> future : consumerFutures) {
                consumed.addAll(future.get(30, TimeUnit.SECONDS));
            }

            assertEquals(items, consumed.size(), name + ": lost or duplicated items");
            boolean[] seen = new boolean[items];
            for (int value : consumed) {
                assertFalse(seen[value], name + ": duplicate " + value);
                seen[value] = true;
            }
            for (Future<List<Integer>> future : consumerFutures) {
                List<Integer> part = future.get();
                for (int i = 1; i < part.size(); i++) {
                    assertTrue(part.get(i - 1) < part.get(i),
                            name + ": FIFO order violated inside one consumer: "
                                    + part.get(i - 1) + " then " + part.get(i));
                }
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("queues")
    @Timeout(90)
    @DisplayName("Много производителей и потребителей: ни потерь, ни дублей")
    void manyProducersManyConsumersNoLossNoDuplicates(
            String name, Supplier<ConcurrentQueue<Integer>> factory) throws Exception {
        final int producers = 4;
        final int itemsPerProducer = 10_000;
        final int total = producers * itemsPerProducer;
        final int consumers = 4;
        ConcurrentQueue<Integer> queue = factory.get();
        AtomicInteger remaining = new AtomicInteger(total);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(producers + consumers);

        try {
            List<Future<List<Integer>>> consumerFutures = new ArrayList<>();
            for (int c = 0; c < consumers; c++) {
                consumerFutures.add(pool.submit(consumer(queue, remaining, start)));
            }
            List<Future<?>> producerFutures = new ArrayList<>();
            for (int p = 0; p < producers; p++) {
                final int producerId = p;
                producerFutures.add(pool.submit(() -> {
                    start.await();
                    int base = producerId * itemsPerProducer;
                    for (int i = 0; i < itemsPerProducer; i++) {
                        final int value = base + i;
                        while (!queue.offer(value)) {
                            Thread.onSpinWait();
                        }
                    }
                    return null;
                }));
            }

            start.countDown();
            for (Future<?> future : producerFutures) {
                future.get(30, TimeUnit.SECONDS);
            }

            boolean[] seen = new boolean[total];
            int consumedCount = 0;
            for (Future<List<Integer>> future : consumerFutures) {
                for (int value : future.get(30, TimeUnit.SECONDS)) {
                    assertTrue(value >= 0 && value < total, name + ": out of range " + value);
                    assertFalse(seen[value], name + ": duplicate " + value);
                    seen[value] = true;
                    consumedCount++;
                }
            }
            assertEquals(total, consumedCount, name + ": lost items");
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private static Callable<List<Integer>> consumer(ConcurrentQueue<Integer> queue,
                                                    AtomicInteger remaining,
                                                    CountDownLatch start) {
        return () -> {
            start.await();
            List<Integer> seen = new ArrayList<>();
            while (true) {
                Integer value = queue.poll();
                if (value != null) {
                    seen.add(value);
                    if (remaining.decrementAndGet() == 0) {
                        break;
                    }
                } else if (remaining.get() == 0) {
                    break;
                } else {
                    Thread.onSpinWait();
                }
            }
            return seen;
        };
    }
}
