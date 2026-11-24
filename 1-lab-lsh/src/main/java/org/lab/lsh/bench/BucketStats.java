package org.lab.lsh.bench;

import org.lab.lsh.LSHIndexOptimized;
import org.lab.lsh.Vector3D;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/** Печатает распределение размеров бакетов на данных бенчмарка. */
public final class BucketStats {

    private BucketStats() {
    }

    public static void main(String[] args) {
        int datasetSize = args.length > 0 ? Integer.parseInt(args[0]) : 50_000;
        int[] ks = BenchParams.K_INTS;

        Random rng = new Random(42L);
        Vector3D[] dataset = new Vector3D[datasetSize];
        for (int i = 0; i < datasetSize; i++) {
            dataset[i] = new Vector3D(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian());
        }

        System.out.println("| k | непустых бакетов | средний размер | средний по запросам | максимум |");
        System.out.println("|---:|---:|---:|---:|---:|");
        for (int k : ks) {
            LSHIndexOptimized index = new LSHIndexOptimized(k, 123L);
            for (Vector3D v : dataset) {
                index.add(v);
            }
            Map<List<Vector3D>, int[]> buckets = new IdentityHashMap<>();
            long weighted = 0;
            int max = 0;
            for (Vector3D v : dataset) {
                List<Vector3D> bucket = index.findDuplicates(v);
                int[] holder = buckets.computeIfAbsent(bucket, ignored -> new int[1]);
                holder[0]++;
                weighted += bucket.size();
                max = Math.max(max, bucket.size());
            }
            int nonEmpty = buckets.size();
            long total = 0;
            for (int[] holder : buckets.values()) {
                total += holder[0];
            }
            double mean = total / (double) nonEmpty;
            double weightedMean = weighted / (double) datasetSize;
            System.out.printf(Locale.ROOT, "| %d | %d | %.0f | %.0f | %d |%n",
                    k, nonEmpty, mean, weightedMean, max);
        }
    }
}
