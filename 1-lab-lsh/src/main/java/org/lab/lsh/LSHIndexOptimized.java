package org.lab.lsh;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * LSH-индекс с тем же API, что у {@link LSHIndex}, но без копирования бакета на чтении.
 */
public final class LSHIndexOptimized {

    // При k > 16 прямая таблица стала бы слишком большой.
    private static final int DIRECT_TABLE_MAX_K = 16;

    private final int k;
    private final double[] planes;
    private final AtomicReferenceArray<Bucket> directTable;
    private final LongBucketMap buckets;

    public LSHIndexOptimized(int k) {
        this(k, System.nanoTime());
    }

    public LSHIndexOptimized(int k, long seed) {
        if (k <= 0) {
            throw new IllegalArgumentException("k must be positive");
        }
        int boundedK = Math.min(k, 63);
        this.k = boundedK;

        double[] flatPlanes = new double[boundedK * 3];
        Random random = new Random(seed);
        for (int i = 0, j = 0; i < boundedK; i++, j += 3) {
            flatPlanes[j] = random.nextGaussian();
            flatPlanes[j + 1] = random.nextGaussian();
            flatPlanes[j + 2] = random.nextGaussian();
        }
        this.planes = flatPlanes;

        if (boundedK <= DIRECT_TABLE_MAX_K) {
            this.directTable = new AtomicReferenceArray<>(1 << boundedK);
            this.buckets = null;
        } else {
            this.directTable = null;
            // Плоскости проходят через начало координат, поэтому в 3D
            // различных sign-паттернов не больше k^2. Хватает таблицы на 4k^2 слотов.
            this.buckets = new LongBucketMap(boundedK * boundedK);
        }
    }

    private long hash(Vector3D v) {
        double x = v.x();
        double y = v.y();
        double z = v.z();
        double[] p = planes;
        // Копим биты сдвигом, затем одним reverse возвращаем порядок baseline:
        // бит i — знак плоскости i.
        long packed = 0L;
        for (int i = 0, j = 0; i < k; i++, j += 3) {
            double dot = x * p[j] + y * p[j + 1] + z * p[j + 2];
            packed = (packed << 1) | (dot >= 0.0 ? 1L : 0L);
        }
        return Long.reverse(packed) >>> (64 - k);
    }

    private Bucket bucketForAdd(long hash) {
        if (directTable != null) {
            int index = (int) hash;
            Bucket bucket = directTable.get(index);
            if (bucket == null) {
                Bucket fresh = new Bucket(hash);
                bucket = directTable.compareAndSet(index, null, fresh)
                        ? fresh
                        : directTable.get(index);
            }
            return bucket;
        }
        return buckets.getOrCreate(hash);
    }

    private Bucket bucketForRead(long hash) {
        return directTable != null ? directTable.get((int) hash) : buckets.get(hash);
    }

    public void add(Vector3D v) {
        bucketForAdd(hash(v)).add(v);
    }

    public List<Vector3D> findDuplicates(Vector3D v) {
        Bucket bucket = bucketForRead(hash(v));
        return bucket == null ? List.of() : bucket.snapshot();
    }

    private static final class Bucket {
        // Ключ бакета для LongBucketMap.
        private final long key;
        private final ArrayList<Vector3D> items = new ArrayList<>(4);
        // Кеш снимка: запись сбрасывает его, первый читатель собирает заново.
        private volatile List<Vector3D> cachedSnapshot;

        Bucket(long key) {
            this.key = key;
        }

        synchronized void add(Vector3D v) {
            items.add(v);
            cachedSnapshot = null;
        }

        List<Vector3D> snapshot() {
            List<Vector3D> snapshot = cachedSnapshot;
            if (snapshot != null) {
                return snapshot;
            }
            synchronized (this) {
                snapshot = cachedSnapshot;
                if (snapshot == null) {
                    snapshot = List.copyOf(items);
                    cachedSnapshot = snapshot;
                }
                return snapshot;
            }
        }
    }

    // Хеш-таблица с открытой адресацией: чтение без блокировок,
    // ключи — примитивные long.
    private static final class LongBucketMap {

        private static final class Table {
            final AtomicReferenceArray<Bucket> slots;
            final int mask;

            Table(int capacity) {
                this.slots = new AtomicReferenceArray<>(capacity);
                this.mask = capacity - 1;
            }
        }

        private volatile Table table;
        private final Object writeLock = new Object();
        // Доступ только под writeLock.
        private int size;

        LongBucketMap(int expectedBuckets) {
            int capacity = 1024;
            while (capacity < expectedBuckets * 4) {
                capacity <<= 1;
            }
            this.table = new Table(capacity);
        }

        Bucket get(long key) {
            Table t = table;
            int i = index(key, t.mask);
            while (true) {
                Bucket bucket = t.slots.get(i);
                if (bucket == null) {
                    return null;
                }
                if (bucket.key == key) {
                    return bucket;
                }
                i = (i + 1) & t.mask;
            }
        }

        Bucket getOrCreate(long key) {
            Bucket existing = get(key);
            if (existing != null) {
                return existing;
            }
            synchronized (writeLock) {
                Table t = table;
                int i = index(key, t.mask);
                while (true) {
                    Bucket bucket = t.slots.get(i);
                    if (bucket == null) {
                        if ((size + 1) * 2 > t.slots.length()) {
                            t = resize(t);
                            i = index(key, t.mask);
                            continue;
                        }
                        bucket = new Bucket(key);
                        t.slots.set(i, bucket);
                        size++;
                        return bucket;
                    }
                    if (bucket.key == key) {
                        return bucket;
                    }
                    i = (i + 1) & t.mask;
                }
            }
        }

        private Table resize(Table old) {
            Table fresh = new Table(old.slots.length() << 1);
            for (int i = 0; i < old.slots.length(); i++) {
                Bucket bucket = old.slots.get(i);
                if (bucket == null) {
                    continue;
                }
                int j = index(bucket.key, fresh.mask);
                while (fresh.slots.get(j) != null) {
                    j = (j + 1) & fresh.mask;
                }
                fresh.slots.set(j, bucket);
            }
            table = fresh;
            return fresh;
        }

        private static int index(long key, int mask) {
            // Перемешиваем биты: иначе линейное пробирование кластеризуется.
            long h = key * 0x9E3779B97F4A7C15L;
            h ^= h >>> 32;
            return (int) h & mask;
        }
    }
}
