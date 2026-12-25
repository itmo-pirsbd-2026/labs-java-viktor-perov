package org.lab.capacity.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.lab.capacity.engine.PlanOutcome;
import org.lab.capacity.obs.Metrics;

class ResultCacheTest {

    @Test
    void hitMissAndLruEviction() {
        try (ResultCache cache = new ResultCache(60_000, 2, new Metrics())) {
            assertNull(cache.get("a"));

            cache.put("a", new PlanOutcome("{\"a\":1}", 1));
            cache.put("b", new PlanOutcome("{\"b\":1}", 1));
            assertNotNull(cache.get("a")); // делает "a" недавно использованной

            cache.put("c", new PlanOutcome("{\"c\":1}", 1));
            assertEquals(2, cache.size());
            assertNull(cache.get("b"), "least recently used entry should be evicted");
            assertNotNull(cache.get("a"));
            assertNotNull(cache.get("c"));
            assertEquals(3, cache.hits());
            assertEquals(2, cache.misses());
        }
    }

    @Test
    void entryExpiresAfterTtl() throws InterruptedException {
        try (ResultCache cache = new ResultCache(1, 4, new Metrics())) {
            cache.put("a", new PlanOutcome("{}", 1));
            Thread.sleep(5);
            assertNull(cache.get("a"));
        }
    }
}
