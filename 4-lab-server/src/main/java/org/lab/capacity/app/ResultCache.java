package org.lab.capacity.app;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

import org.lab.capacity.engine.PlanOutcome;
import org.lab.capacity.obs.Metrics;

/**
 * LRU-кэш успешных отчётов с TTL. Ключ — SHA-256 сырой спецификации плюс
 * fingerprint опций; кэш не различает канонически эквивалентные YAML.
 */
public final class ResultCache implements AutoCloseable {

    private static final long SWEEP_PERIOD_SECONDS = 60;

    private record Entry(String json, long elapsedMs, long expiresAtNanos) {
    }

    private final Map<String, Entry> entries;
    private final long ttlNanos;
    private final Metrics metrics;
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final ScheduledExecutorService sweeper;

    public ResultCache(long ttlMs, int maxEntries, Metrics metrics) {
        if (ttlMs <= 0 || maxEntries <= 0) {
            throw new IllegalArgumentException("invalid cache configuration");
        }
        this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(ttlMs);
        this.metrics = metrics;
        this.entries = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, ResultCache.Entry> eldest) {
                return size() > maxEntries;
            }
        });
        this.sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "capacity-cache-sweeper");
            thread.setDaemon(true);
            return thread;
        });
        this.sweeper.scheduleAtFixedRate(this::sweep, SWEEP_PERIOD_SECONDS, SWEEP_PERIOD_SECONDS, TimeUnit.SECONDS);
    }

    public PlanOutcome get(String key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            misses.increment();
            metrics.counter("capacity_cache_misses_total", "Result cache misses");
            return null;
        }
        if (System.nanoTime() > entry.expiresAtNanos()) {
            // Условное удаление: не вытесняем свежую запись, положенную другим
            // потоком между чтением и удалением.
            entries.remove(key, entry);
            misses.increment();
            metrics.counter("capacity_cache_misses_total", "Result cache misses");
            return null;
        }
        hits.increment();
        metrics.counter("capacity_cache_hits_total", "Result cache hits");
        return new PlanOutcome(entry.json(), entry.elapsedMs());
    }

    public void put(String key, PlanOutcome outcome) {
        entries.put(key, new Entry(outcome.json(), outcome.elapsedMs(), System.nanoTime() + ttlNanos));
    }

    public int size() {
        return entries.size();
    }

    public long hits() {
        return hits.sum();
    }

    public long misses() {
        return misses.sum();
    }

    public void sweep() {
        long now = System.nanoTime();
        synchronized (entries) {
            entries.entrySet().removeIf(e -> now > e.getValue().expiresAtNanos());
        }
    }

    @Override
    public void close() {
        sweeper.shutdownNow();
    }
}
