import java.util.Random;

/**
 * Быстрое сравнение вариантов сборки хеша без JMH.
 * Запуск: java HashExperiment.java [k]
 */
public final class HashExperiment {
    private static double[] planes;
    private static int k;
    private static long sink;

    interface Hasher {
        long hash(double x, double y, double z, double[] p, int k);
    }

    public static void main(String[] args) {
        k = args.length > 0 ? Integer.parseInt(args[0]) : 12;
        Random rng = new Random(42L);
        planes = new double[k * 3];
        for (int i = 0; i < planes.length; i++) {
            planes[i] = rng.nextGaussian();
        }
        double[][] queries = new double[1024][3];
        for (double[] q : queries) {
            q[0] = rng.nextGaussian();
            q[1] = rng.nextGaussian();
            q[2] = rng.nextGaussian();
        }

        String[] names = {"branched", "branchless-serial", "branchless-4acc", "branched-4acc", "shift-reverse"};
        Hasher[] hashers = {HashExperiment::branched, HashExperiment::branchlessSerial,
                HashExperiment::branchlessFourAcc, HashExperiment::branchedFourAcc,
                HashExperiment::shiftReverse};

        for (int round = 0; round < 2; round++) {
            for (int h = 0; h < hashers.length; h++) {
                long ops = measure(hashers[h], queries);
                double nsPerOp = ops <= 0 ? Double.NaN : 2_000_000_000.0 / ops;
                if (round == 1) {
                    System.out.printf(java.util.Locale.ROOT, "k=%d %-20s %8.2f ns/op%n", k, names[h], nsPerOp);
                }
            }
        }
        System.out.println("sink=" + sink);
    }

    /** Работает две секунды и возвращает число операций. */
    private static long measure(Hasher hasher, double[][] queries) {
        long ops = 0;
        long deadline = System.nanoTime() + 2_000_000_000L;
        long local = 0;
        double[] p = planes;
        int kk = k;
        while (true) {
            for (int i = 0; i < 4096; i++) {
                double[] q = queries[i & 1023];
                local += hasher.hash(q[0], q[1], q[2], p, kk);
                ops++;
            }
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
        sink += local;
        return ops;
    }

    private static long bit(double dot) {
        long raw = Double.doubleToRawLongBits(dot);
        long nn = (raw >>> 63) ^ 1L;
        nn |= (raw << 1) == 0 ? 1L : 0L;
        nn &= dot == dot ? 1L : 0L;
        return nn;
    }

    static long branched(double x, double y, double z, double[] p, int k) {
        long hash = 0L;
        for (int i = 0, j = 0; i < k; i++, j += 3) {
            double dot = x * p[j] + y * p[j + 1] + z * p[j + 2];
            if (dot >= 0.0) {
                hash |= 1L << i;
            }
        }
        return hash;
    }

    static long branchlessSerial(double x, double y, double z, double[] p, int k) {
        long hash = 0L;
        for (int i = 0, j = 0; i < k; i++, j += 3) {
            hash |= bit(x * p[j] + y * p[j + 1] + z * p[j + 2]) << i;
        }
        return hash;
    }

    static long branchlessFourAcc(double x, double y, double z, double[] p, int k) {
        long h0 = 0L, h1 = 0L, h2 = 0L, h3 = 0L;
        int i = 0, j = 0;
        int limit = k & ~3;
        for (; i < limit; i += 4, j += 12) {
            h0 |= bit(x * p[j] + y * p[j + 1] + z * p[j + 2]) << i;
            h1 |= bit(x * p[j + 3] + y * p[j + 4] + z * p[j + 5]) << (i + 1);
            h2 |= bit(x * p[j + 6] + y * p[j + 7] + z * p[j + 8]) << (i + 2);
            h3 |= bit(x * p[j + 9] + y * p[j + 10] + z * p[j + 11]) << (i + 3);
        }
        long hash = h0 | h1 | h2 | h3;
        for (; i < k; i++, j += 3) {
            hash |= bit(x * p[j] + y * p[j + 1] + z * p[j + 2]) << i;
        }
        return hash;
    }

    static long branchedFourAcc(double x, double y, double z, double[] p, int k) {
        long h0 = 0L, h1 = 0L, h2 = 0L, h3 = 0L;
        int i = 0, j = 0;
        int limit = k & ~3;
        for (; i < limit; i += 4, j += 12) {
            if (x * p[j] + y * p[j + 1] + z * p[j + 2] >= 0.0) h0 |= 1L << i;
            if (x * p[j + 3] + y * p[j + 4] + z * p[j + 5] >= 0.0) h1 |= 1L << (i + 1);
            if (x * p[j + 6] + y * p[j + 7] + z * p[j + 8] >= 0.0) h2 |= 1L << (i + 2);
            if (x * p[j + 9] + y * p[j + 10] + z * p[j + 11] >= 0.0) h3 |= 1L << (i + 3);
        }
        long hash = h0 | h1 | h2 | h3;
        for (; i < k; i++, j += 3) {
            if (x * p[j] + y * p[j + 1] + z * p[j + 2] >= 0.0) hash |= 1L << i;
        }
        return hash;
    }

    static long shiftReverse(double x, double y, double z, double[] p, int k) {
        long hash = 0L;
        for (int i = 0, j = 0; i < k; i++, j += 3) {
            double dot = x * p[j] + y * p[j + 1] + z * p[j + 2];
            hash = (hash << 1) | (dot >= 0.0 ? 1L : 0L);
        }
        return Long.reverse(hash) >>> (64 - k);
    }
}
