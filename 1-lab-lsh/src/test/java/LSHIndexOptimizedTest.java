import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lab.lsh.LSHIndex;
import org.lab.lsh.LSHIndexOptimized;
import org.lab.lsh.Vector3D;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LSHIndexOptimizedTest {

    @ParameterizedTest(name = "[{index}] k={0} produces the same buckets as the baseline")
    @ValueSource(ints = {1, 8, 12, 16, 20, 63, 128})
    @DisplayName("Оптимизированный индекс совпадает с базовым по составу бакетов")
    void matchesBaselineBuckets(int k) {
        LSHIndex baseline = new LSHIndex(k, 2026L);
        LSHIndexOptimized optimized = new LSHIndexOptimized(k, 2026L);

        Random rng = new Random(11L);
        List<Vector3D> data = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) {
            Vector3D v = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
            data.add(v);
            baseline.add(v);
            optimized.add(v);
        }

        for (int i = 0; i < 500; i++) {
            Vector3D q = (i % 3 == 0)
                    ? data.get(rng.nextInt(data.size()))
                    : new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
            assertEquals(baseline.findDuplicates(q), optimized.findDuplicates(q),
                    "bucket content differs for k=" + k + ", query=" + q);
        }
    }

    @ParameterizedTest(name = "[{index}] invalid k={0}")
    @ValueSource(ints = {0, -1, -100})
    @DisplayName("Некорректное число гиперплоскостей отклоняется")
    void rejectsInvalidK(int invalidK) {
        assertThrows(IllegalArgumentException.class, () -> new LSHIndexOptimized(invalidK, 1L));
    }

    @Test
    @DisplayName("Запрос несуществующего бакета возвращает пустой список")
    void emptyBucketReturnsEmptyList() {
        LSHIndexOptimized index = new LSHIndexOptimized(12, 42L);
        index.add(new Vector3D(1.0, 0.0, 0.0));

        List<Vector3D> res = index.findDuplicates(new Vector3D(-1.0, -1.0, -1.0));
        assertTrue(res.isEmpty());
    }

    @Test
    @DisplayName("Параллельная добавка идентичных векторов сохраняет их в одном бакете")
    void concurrentIdenticalVectorsAllPresent() throws Exception {
        final int threads = 8;
        final int perThread = 500;
        LSHIndexOptimized index = new LSHIndexOptimized(12, 555L);
        Vector3D target = new Vector3D(0.25, -0.75, 0.5);

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    for (int i = 0; i < perThread; i++) {
                        index.add(target);
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }

            assertEquals(threads * perThread, index.findDuplicates(target).size());
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("Параллельная вставка и чтение не теряют элементы")
    void concurrentAddAndReadConsistency() throws Exception {
        final int writers = 4;
        final int readers = 4;
        final int iterations = 2_000;
        LSHIndexOptimized index = new LSHIndexOptimized(12, 2026L);
        Vector3D anchor = new Vector3D(1.0, 1.0, 1.0);
        index.add(anchor);

        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(writers + readers);
        try {
            List<Future<List<Vector3D>>> writerFutures = new ArrayList<>();
            List<Future<?>> readerFutures = new ArrayList<>();
            for (int w = 0; w < writers; w++) {
                final int writerId = w;
                writerFutures.add(pool.submit(() -> {
                    Random rng = new Random(10_000L + writerId);
                    startGate.await();
                    List<Vector3D> added = new ArrayList<>(iterations);
                    for (int i = 0; i < iterations; i++) {
                        Vector3D v = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
                        index.add(v);
                        added.add(v);
                    }
                    return added;
                }));
            }
            for (int r = 0; r < readers; r++) {
                final int readerId = r;
                readerFutures.add(pool.submit(() -> {
                    Random rng = new Random(20_000L + readerId);
                    startGate.await();
                    for (int i = 0; i < iterations; i++) {
                        Vector3D probe = (i % 5 == 0)
                                ? anchor
                                : new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
                        List<Vector3D> bucket = index.findDuplicates(probe);
                        if (i % 5 == 0) {
                            assertTrue(bucket.contains(anchor));
                        }
                    }
                    return null;
                }));
            }

            startGate.countDown();
            for (Future<List<Vector3D>> f : writerFutures) {
                for (Vector3D v : f.get()) {
                    assertTrue(index.findDuplicates(v).contains(v), "lost vector: " + v);
                }
            }
            for (Future<?> f : readerFutures) {
                f.get();
            }

            assertTrue(index.findDuplicates(anchor).contains(anchor));
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest(name = "[{index}] k={0}")
    @ValueSource(ints = {1, 4, 12, 16, 20, 32, 63})
    @DisplayName("Особые значения double дают те же бакеты, что и baseline")
    void matchesBaselineOnSpecialFloats(int k) {
        LSHIndex baseline = new LSHIndex(k, 99L);
        LSHIndexOptimized optimized = new LSHIndexOptimized(k, 99L);

        // Та же проверка dot >= 0.0, что в baseline: -0.0 неотрицателен,
        // NaN отрицателен, бесконечности идут по знаку.
        List<Vector3D> data = List.of(
                new Vector3D(0.0, 0.0, 0.0),
                new Vector3D(-0.0, -0.0, -0.0),
                new Vector3D(1.0, -0.0, 0.0),
                new Vector3D(Double.NaN, 1.0, 0.0),
                new Vector3D(1.0, Double.NaN, 0.0),
                new Vector3D(Double.POSITIVE_INFINITY, 0.0, 0.0),
                new Vector3D(Double.NEGATIVE_INFINITY, 0.0, 0.0),
                new Vector3D(Double.MIN_VALUE, -Double.MIN_VALUE, 0.0)
        );
        for (Vector3D v : data) {
            baseline.add(v);
            optimized.add(v);
        }
        for (Vector3D v : data) {
            assertEquals(baseline.findDuplicates(v), optimized.findDuplicates(v),
                    "bucket content differs for k=" + k + ", query=" + v);
        }
    }

    @Test
    @DisplayName("k больше 63 безопасно ограничивается")
    void boundedKLargerThan63() {
        LSHIndexOptimized index = new LSHIndexOptimized(500, 9L);
        Vector3D v = new Vector3D(0.1, 0.2, 0.3);
        index.add(v);
        assertFalse(index.findDuplicates(v).isEmpty());
    }
}
