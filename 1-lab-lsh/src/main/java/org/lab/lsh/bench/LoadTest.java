package org.lab.lsh.bench;

import com.sun.management.OperatingSystemMXBean;

import org.lab.lsh.LSHIndex;
import org.lab.lsh.LSHIndexOptimized;
import org.lab.lsh.Vector3D;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Нагрузочный стенд: QPS, латентность, CPU, heap и GC под чтением
 * и смешанной нагрузкой.
 */
public final class LoadTest {

    private static final int QUERY_COUNT = 1024;
    /** Окно замера латентности: 4096 операций. */
    private static final int BATCH_OPS = 4096;
    /** Оценка числа окон в секунду для размера буфера. */
    private static final int WINDOWS_PER_SECOND_ESTIMATE = 1 << 14;
    private static final int MAX_SAMPLE_CAPACITY = 1 << 19;
    private static final int MIN_SAMPLE_CAPACITY = 1 << 12;

    private LoadTest() {
    }

    public static void main(String[] args) throws Exception {
        Options options = Options.parse(args);
        System.out.println(options);

        Random rng = new Random(42L);
        Vector3D[] dataset = new Vector3D[options.datasetSize];
        for (int i = 0; i < dataset.length; i++) {
            dataset[i] = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
        }
        Vector3D[] queries = new Vector3D[QUERY_COUNT];
        for (int i = 0; i < queries.length; i++) {
            queries[i] = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
        }

        for (int threadCount : options.threads) {
            runScenario(options, dataset, queries, threadCount);
        }
    }

    private static void runScenario(Options options, Vector3D[] dataset, Vector3D[] queries,
                                    int threadCount) throws InterruptedException {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();

        System.gc();
        sleepQuietly(150);
        long heapBefore = memory.getHeapMemoryUsage().getUsed();

        long buildStart = System.nanoTime();
        IndexOps index = buildIndex(options, dataset);
        long buildNanos = System.nanoTime() - buildStart;

        System.gc();
        sleepQuietly(150);
        long heapAfterBuild = memory.getHeapMemoryUsage().getUsed();
        long buildRetainedBytes = Math.max(0L, heapAfterBuild - heapBefore);

        // Прогреваем JIT и кеши индекса перед замером.
        runLoad(index, queries, options, threadCount, options.warmupSeconds, null);
        // Собираем мусор прогрева, иначе он попадёт в пик heap.
        System.gc();
        sleepQuietly(150);

        List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
        long gcCountBefore = sumGcCount(gcBeans);
        long gcTimeBefore = sumGcTime(gcBeans);

        AtomicBoolean stop = new AtomicBoolean();
        Monitor monitor = new Monitor(stop, memory);
        Thread monitorThread = new Thread(monitor, "resource-monitor");
        monitorThread.setDaemon(true);
        monitorThread.start();

        OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long cpuNanosBefore = os.getProcessCpuTime();
        RunResult result = runLoad(index, queries, options, threadCount, options.durationSeconds, stop);
        long cpuNanos = os.getProcessCpuTime() - cpuNanosBefore;
        monitorThread.join();
        stop.set(true);

        long gcCount = sumGcCount(gcBeans) - gcCountBefore;
        long gcTimeMs = sumGcTime(gcBeans) - gcTimeBefore;

        long ops = result.ops;
        long elapsedNanos = result.elapsedNanos;
        if (ops == 0) {
            throw new IllegalStateException("no operations recorded");
        }
        double seconds = elapsedNanos / 1_000_000_000.0;
        double qps = ops / seconds;
        // Время на операцию в пересчёте на все потоки: для N потоков это latency / N.
        double aggregateNs = elapsedNanos / (double) ops;
        // Загрузка CPU в ядрах: процессорное время / время замера.
        double cpuCoresAvg = cpuNanos / (double) elapsedNanos;

        long[] samples = result.samples;
        long sampleSum = 0;
        for (long sample : samples) {
            sampleSum += sample;
        }
        double meanNs = samples.length == 0
                ? 0.0
                : sampleSum / (double) samples.length / BATCH_OPS;
        Arrays.sort(samples);
        double p50 = percentile(samples, 0.50) / BATCH_OPS;
        double p99 = percentile(samples, 0.99) / BATCH_OPS;
        double p999 = percentile(samples, 0.999) / BATCH_OPS;
        // Освобождаем буферы до замера retained heap.
        result = null;
        samples = new long[0];

        System.gc();
        sleepQuietly(150);
        double heapPeakMb = monitor.peakHeapBytes / (1024.0 * 1024.0);
        double heapRetainedMb = memory.getHeapMemoryUsage().getUsed() / (1024.0 * 1024.0);

        System.out.printf(Locale.ROOT,
                "RESULT impl=%s k=%d dataset=%d mode=%s threads=%d duration_s=%.1f "
                        + "ops=%d qps=%.0f mean_ns=%.2f aggregate_ns=%.2f "
                        + "p50_ns=%.2f p99_ns=%.2f p999_ns=%.2f "
                        + "process_cpu_cores_avg=%.2f process_cpu_fraction_peak=%.3f "
                        + "heap_peak_mb=%.1f heap_retained_mb=%.1f "
                        + "build_ms=%.3f build_retained_mb=%.2f gc_count=%d gc_ms=%d%n",
                options.impl, options.k, options.datasetSize, options.mode, threadCount,
                seconds, ops, qps, meanNs, aggregateNs, p50, p99, p999,
                cpuCoresAvg,
                monitor.peakProcessFraction,
                heapPeakMb, heapRetainedMb,
                buildNanos / 1_000_000.0, buildRetainedBytes / (1024.0 * 1024.0),
                gcCount, gcTimeMs);
    }

    /** Запускает воркеры и возвращает их выборки. */
    private static RunResult runLoad(IndexOps index, Vector3D[] queries, Options options,
                                     int threadCount, int seconds,
                                     AtomicBoolean externalStop) throws InterruptedException {
        AtomicBoolean stop = externalStop == null ? new AtomicBoolean() : externalStop;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch go = new CountDownLatch(1);
        int sampleCapacity = (int) Math.max(MIN_SAMPLE_CAPACITY,
                Math.min(MAX_SAMPLE_CAPACITY,
                        (long) seconds * WINDOWS_PER_SECOND_ESTIMATE));
        Worker[] workers = new Worker[threadCount];
        Thread[] threads = new Thread[threadCount];
        for (int t = 0; t < threadCount; t++) {
            workers[t] = new Worker(t, index, queries, options, sampleCapacity, ready, go, stop);
            threads[t] = new Thread(workers[t], "load-" + t);
            // Daemon-потоки не держат JVM, если main упадёт до join.
            threads[t].setDaemon(true);
            threads[t].start();
        }
        ready.await();
        long start = System.nanoTime();
        go.countDown();
        try {
            Thread.sleep(seconds * 1000L);
        } finally {
            stop.set(true);
            for (Thread thread : threads) {
                thread.join();
            }
        }
        long elapsed = System.nanoTime() - start;

        for (Worker worker : workers) {
            if (worker.failure != null) {
                throw new IllegalStateException("load worker failed", worker.failure);
            }
        }

        long ops = 0;
        int totalSamples = 0;
        for (Worker worker : workers) {
            ops += worker.ops;
            totalSamples += worker.sampleCount;
        }
        long[] merged = new long[totalSamples];
        int offset = 0;
        for (Worker worker : workers) {
            System.arraycopy(worker.samples, 0, merged, offset, worker.sampleCount);
            offset += worker.sampleCount;
        }
        return new RunResult(ops, elapsed, merged);
    }

    private record RunResult(long ops, long elapsedNanos, long[] samples) {
    }

    private static IndexOps buildIndex(Options options, Vector3D[] dataset) {
        if (options.impl == LshBenchmark.Impl.BASELINE) {
            LSHIndex index = new LSHIndex(options.k, 123L);
            for (Vector3D v : dataset) {
                index.add(v);
            }
            return new IndexOps() {
                @Override
                public void add(Vector3D v) {
                    index.add(v);
                }

                @Override
                public List<Vector3D> findDuplicates(Vector3D v) {
                    return index.findDuplicates(v);
                }
            };
        }
        LSHIndexOptimized index = new LSHIndexOptimized(options.k, 123L);
        for (Vector3D v : dataset) {
            index.add(v);
        }
        return new IndexOps() {
            @Override
            public void add(Vector3D v) {
                index.add(v);
            }

            @Override
            public List<Vector3D> findDuplicates(Vector3D v) {
                return index.findDuplicates(v);
            }
        };
    }

    private static double percentile(long[] sorted, double q) {
        if (sorted.length == 0) {
            return 0.0;
        }
        int idx = (int) Math.round(q * (sorted.length - 1));
        return sorted[Math.min(sorted.length - 1, Math.max(0, idx))];
    }

    private static long sumGcCount(List<GarbageCollectorMXBean> beans) {
        long sum = 0;
        for (GarbageCollectorMXBean bean : beans) {
            sum += Math.max(0L, bean.getCollectionCount());
        }
        return sum;
    }

    private static long sumGcTime(List<GarbageCollectorMXBean> beans) {
        long sum = 0;
        for (GarbageCollectorMXBean bean : beans) {
            sum += Math.max(0L, bean.getCollectionTime());
        }
        return sum;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Мономорфный вызов: JIT девиртуализирует его. */
    private interface IndexOps {
        void add(Vector3D v);

        List<Vector3D> findDuplicates(Vector3D v);
    }

    private static final class Worker implements Runnable {
        private final int id;
        private final IndexOps index;
        private final Vector3D[] queries;
        private final Options options;
        private final CountDownLatch ready;
        private final CountDownLatch go;
        private final AtomicBoolean stop;

        private final int sampleCapacity;
        final long[] samples;
        volatile long ops;
        volatile int sampleCount;
        volatile Throwable failure;

        Worker(int id, IndexOps index, Vector3D[] queries, Options options,
               int sampleCapacity, CountDownLatch ready, CountDownLatch go,
               AtomicBoolean stop) {
            this.id = id;
            this.index = index;
            this.queries = queries;
            this.options = options;
            this.sampleCapacity = sampleCapacity;
            this.samples = new long[sampleCapacity];
            this.ready = ready;
            this.go = go;
            this.stop = stop;
        }

        @Override
        public void run() {
            ready.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                Random rng = new Random(10_000L + id);
                int queryIndex = id * 31;
                long localOps = 0;
                int written = 0;
                long totalSamples = 0;
                int batch = 0;
                long batchStart = System.nanoTime();
                long[] localSamples = samples;
                boolean mixed = options.writePercent > 0;

                while (!stop.get()) {
                    // Проверяем stop раз в 64 операции: volatile-чтение на каждой
                    // заметно на фоне запроса в 8 нс.
                    for (int n = 0; n < 64; n++) {
                        if (mixed && rng.nextInt(100) < options.writePercent) {
                            index.add(new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian()));
                        } else {
                            index.findDuplicates(queries[queryIndex]);
                            queryIndex = (queryIndex + 1) & (QUERY_COUNT - 1);
                        }
                        localOps++;
                        if (++batch == BATCH_OPS) {
                            long now = System.nanoTime();
                            localSamples[written++] = now - batchStart;
                            totalSamples++;
                            if (written == sampleCapacity) {
                                written = 0;
                            }
                            batch = 0;
                            batchStart = now;
                        }
                    }
                }
                ops = localOps;
                sampleCount = (int) Math.min(totalSamples, sampleCapacity);
            } catch (Throwable t) {
                failure = t;
                stop.set(true);
            }
        }
    }

    private static final class Monitor implements Runnable {
        private final AtomicBoolean stop;
        private final MemoryMXBean memory;
        private final OperatingSystemMXBean os;

        /** Пик process CPU в долях от всей машины (macOS). */
        volatile double peakProcessFraction;
        volatile long peakHeapBytes;

        Monitor(AtomicBoolean stop, MemoryMXBean memory) {
            this.stop = stop;
            this.memory = memory;
            this.os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        }

        @Override
        public void run() {
            while (!stop.get()) {
                double cpu = os.getProcessCpuLoad();
                if (cpu >= 0.0) {
                    peakProcessFraction = Math.max(peakProcessFraction, cpu);
                }
                peakHeapBytes = Math.max(peakHeapBytes, memory.getHeapMemoryUsage().getUsed());
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static final class Options {
        LshBenchmark.Impl impl = LshBenchmark.Impl.OPTIMIZED;
        int k = 12;
        int datasetSize = 200_000;
        int[] threads = {1, 4, 8};
        int durationSeconds = 10;
        int warmupSeconds = 3;
        int writePercent = 0;
        String mode = "read";

        static Options parse(String[] args) {
            Options options = new Options();
            for (String arg : args) {
                int eq = arg.indexOf('=');
                if (eq < 0) {
                    throw new IllegalArgumentException("expected key=value, got: " + arg);
                }
                String key = arg.substring(0, eq);
                String value = arg.substring(eq + 1);
                switch (key) {
                    case "impl" -> options.impl = LshBenchmark.Impl.valueOf(value.toUpperCase(Locale.ROOT));
                    case "k" -> options.k = Integer.parseInt(value);
                    case "dataset" -> options.datasetSize = Integer.parseInt(value);
                    case "threads" -> options.threads = parseThreads(value);
                    case "duration" -> options.durationSeconds = Integer.parseInt(value);
                    case "warmup" -> options.warmupSeconds = Integer.parseInt(value);
                    case "writePercent" -> {
                        options.writePercent = Integer.parseInt(value);
                        options.mode = options.writePercent > 0 ? "mixed" : "read";
                    }
                    default -> throw new IllegalArgumentException("unknown option: " + key);
                }
            }
            if (options.k <= 0) {
                throw new IllegalArgumentException("k must be positive");
            }
            if (options.datasetSize <= 0) {
                throw new IllegalArgumentException("dataset must be positive");
            }
            if (options.durationSeconds <= 0) {
                throw new IllegalArgumentException("duration must be positive");
            }
            if (options.warmupSeconds < 0) {
                throw new IllegalArgumentException("warmup must be non-negative");
            }
            if (options.writePercent < 0 || options.writePercent > 100) {
                throw new IllegalArgumentException("writePercent must be in [0, 100]");
            }
            if (options.threads.length == 0) {
                throw new IllegalArgumentException("at least one thread count is required");
            }
            for (int threadCount : options.threads) {
                if (threadCount <= 0) {
                    throw new IllegalArgumentException("thread counts must be positive");
                }
            }
            return options;
        }

        private static int[] parseThreads(String value) {
            String[] parts = value.split(",");
            int[] result = new int[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = Integer.parseInt(parts[i].trim());
            }
            return result;
        }

        @Override
        public String toString() {
            return "LoadTest impl=" + impl + " k=" + k + " dataset=" + datasetSize
                    + " threads=" + Arrays.toString(threads)
                    + " duration=" + durationSeconds + "s warmup=" + warmupSeconds + "s"
                    + " writePercent=" + writePercent + " (" + mode + ")";
        }
    }
}
