package org.lab.queue.bench;

import org.lab.queue.ConcurrentQueue;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Group;
import org.openjdk.jmh.annotations.GroupThreads;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.TimeUnit;

/**
 * Пропускная способность JMH: N производителей и N потребителей в группе.
 *
 * <p>JMH считает одну операцию на вызов метода. Производитель при заполненной
 * очереди и потребитель при пустой ждут через {@link Thread#onSpinWait()}, так
 * что все реализации делают одинаковую полезную работу. Очередь предзаполняется
 * параметром {@code prefill}: от него зависит занятость и, как следствие,
 * результат группы.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Fork(1)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class QueueThroughputBenchmark {

    @State(Scope.Group)
    public static class GroupState {
        @Param({"LOCKED", "LINKED", "RING"})
        public Impl impl;

        @Param({"2097152"})
        public int capacity;

        @Param({"65536"})
        public int prefill;

        ConcurrentQueue<Integer> queue;

        @Setup(Level.Trial)
        public void setup() {
            queue = impl.create(capacity);
            BenchSupport.prefill(queue, prefill);
        }

        boolean offer(int value) {
            while (!queue.offer(BenchSupport.VALUES[value])) {
                Thread.onSpinWait();
            }
            return true;
        }

        Integer poll() {
            Integer value;
            while ((value = queue.poll()) == null) {
                Thread.onSpinWait();
            }
            return value;
        }
    }

    @State(Scope.Thread)
    public static class Cursor {
        int index;

        int next() {
            return index++ & 127;
        }
    }

    @Benchmark
    @Group("p1c1")
    @GroupThreads(1)
    public boolean producer1x1(GroupState state, Cursor cursor) {
        return state.offer(cursor.next());
    }

    @Benchmark
    @Group("p1c1")
    @GroupThreads(1)
    public Integer consumer1x1(GroupState state) {
        return state.poll();
    }

    @Benchmark
    @Group("p4c4")
    @GroupThreads(4)
    public boolean producer4x4(GroupState state, Cursor cursor) {
        return state.offer(cursor.next());
    }

    @Benchmark
    @Group("p4c4")
    @GroupThreads(4)
    public Integer consumer4x4(GroupState state) {
        return state.poll();
    }

    @Benchmark
    @Group("p8c8")
    @GroupThreads(8)
    public boolean producer8x8(GroupState state, Cursor cursor) {
        return state.offer(cursor.next());
    }

    @Benchmark
    @Group("p8c8")
    @GroupThreads(8)
    public Integer consumer8x8(GroupState state) {
        return state.poll();
    }
}
