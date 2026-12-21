package org.lab.queue.bench;

import org.lab.queue.ConcurrentQueue;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.TimeUnit;

/**
 * Стоимость пары offer + poll в одном потоке без contention.
 *
 * <p>Одна операция занимает единицы наносекунд, а таймер macOS грубее. Поэтому
 * бенчмарк делает батч из {@value #BATCH} пар и объявляет его через
 * {@link OperationsPerInvocation}: JMH пересчитывает и среднее, и перцентили
 * на одну пару.
 */
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(1)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class QueueLatencyBenchmark {

    static final int BATCH = 1024;

    @State(Scope.Thread)
    public static class ThreadState {
        @Param({"LOCKED", "LINKED", "RING"})
        public Impl impl;

        ConcurrentQueue<Integer> queue;
        int index;

        @Setup(Level.Trial)
        public void setup() {
            queue = impl.create(1 << 16);
            // Держим очередь непустой: offer и poll работают с разными концами.
            BenchSupport.prefill(queue, 1024);
        }
    }

    @Benchmark
    @OperationsPerInvocation(BATCH)
    public void offerPoll(ThreadState state) {
        ConcurrentQueue<Integer> queue = state.queue;
        int index = state.index;
        for (int i = 0; i < BATCH; i++) {
            queue.offer(BenchSupport.VALUES[index++ & 127]);
            queue.poll();
        }
        state.index = index;
    }
}
