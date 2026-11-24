package org.lab.lsh.bench;

import org.lab.lsh.LSHIndex;
import org.lab.lsh.LSHIndexOptimized;
import org.lab.lsh.Vector3D;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/** Пропускная способность при одном и восьми читателях. */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Fork(1)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class ThroughputBenchmark {

    @Param({"BASELINE", "OPTIMIZED"})
    public LshBenchmark.Impl impl;

    @Param({"12"})
    public int k;

    @Param({"50000"})
    public int datasetSize;

    private Vector3D[] queries;
    private LSHIndex baselineIndex;
    private LSHIndexOptimized optimizedIndex;

    @Setup(Level.Trial)
    public void setupTrial() {
        Random rng = new Random(42L);
        Vector3D[] dataset = new Vector3D[datasetSize];
        for (int i = 0; i < datasetSize; i++) {
            dataset[i] = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
        }

        queries = new Vector3D[1024];
        for (int i = 0; i < queries.length; i++) {
            queries[i] = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
        }

        if (impl == LshBenchmark.Impl.BASELINE) {
            baselineIndex = new LSHIndex(k, 123L);
            for (Vector3D v : dataset) {
                baselineIndex.add(v);
            }
        } else {
            optimizedIndex = new LSHIndexOptimized(k, 123L);
            for (Vector3D v : dataset) {
                optimizedIndex.add(v);
            }
        }
    }

    @State(Scope.Thread)
    public static class ThreadCursor {
        int idx;
    }

    private List<Vector3D> findDuplicates(Vector3D q) {
        return impl == LshBenchmark.Impl.BASELINE
                ? baselineIndex.findDuplicates(q)
                : optimizedIndex.findDuplicates(q);
    }

    @Benchmark
    public void querySingleThread(ThreadCursor tc, Blackhole bh) {
        bh.consume(findDuplicates(queries[(tc.idx++) & 1023]));
    }

    @Benchmark
    @Threads(8)
    public void queryEightThreads(ThreadCursor tc, Blackhole bh) {
        bh.consume(findDuplicates(queries[(tc.idx++) & 1023]));
    }
}
