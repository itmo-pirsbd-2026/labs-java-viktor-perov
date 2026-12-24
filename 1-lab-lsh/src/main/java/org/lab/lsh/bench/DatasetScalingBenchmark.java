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
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/** Как построение и поиск масштабируются с размером датасета. */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(1)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class DatasetScalingBenchmark {

    @Param({"BASELINE", "OPTIMIZED"})
    public LshBenchmark.Impl impl;

    @Param({"10000", "50000", "200000"})
    public int datasetSize;

    @Param({"12"})
    public int k;

    private Vector3D[] dataset;
    private Vector3D[] queries;
    private LSHIndex baselineIndex;
    private LSHIndexOptimized optimizedIndex;

    @Setup(Level.Trial)
    public void setupTrial() {
        Random rng = new Random(7L);
        dataset = new Vector3D[datasetSize];
        for (int i = 0; i < datasetSize; i++) {
            dataset[i] = new Vector3D(
                    rng.nextGaussian(),
                    rng.nextGaussian(),
                    rng.nextGaussian()
            );
        }

        queries = new Vector3D[1024];
        for (int i = 0; i < queries.length; i++) {
            queries[i] = new Vector3D(
                    rng.nextGaussian(),
                    rng.nextGaussian(),
                    rng.nextGaussian()
            );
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

    @Benchmark
    public void findDuplicatesSingleThread(ThreadCursor tc, Blackhole bh) {
        Vector3D q = queries[(tc.idx++) & 1023];
        List<Vector3D> res = impl == LshBenchmark.Impl.BASELINE
                ? baselineIndex.findDuplicates(q)
                : optimizedIndex.findDuplicates(q);
        bh.consume(res);
    }

    @Benchmark
    public void buildIndex(Blackhole bh) {
        if (impl == LshBenchmark.Impl.BASELINE) {
            LSHIndex index = new LSHIndex(k, 123L);
            for (Vector3D v : dataset) {
                index.add(v);
            }
            bh.consume(index);
        } else {
            LSHIndexOptimized index = new LSHIndexOptimized(k, 123L);
            for (Vector3D v : dataset) {
                index.add(v);
            }
            bh.consume(index);
        }
    }
}
