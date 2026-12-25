package org.lab.capacity.obs;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MetricsTest {

    @Test
    void rendersCountersDurationsAndGauges() {
        Metrics metrics = new Metrics();
        metrics.counter("capacity_requests_total", "Requests", "method", "GET", "status", "200");
        metrics.counter("capacity_requests_total", "Requests", "method", "GET", "status", "200");
        metrics.duration("capacity_duration_seconds", "Duration", 1_500_000L, "method", "GET");
        metrics.gauge("capacity_inflight", "Inflight", () -> 7L);

        String text = metrics.render();
        assertTrue(text.contains("# TYPE capacity_requests_total counter"), text);
        assertTrue(text.contains("capacity_requests_total{method=\"GET\",status=\"200\"} 2"), text);
        assertTrue(text.contains("capacity_duration_seconds_sum{method=\"GET\"} 0.0015"), text);
        assertTrue(text.contains("capacity_duration_seconds_count{method=\"GET\"} 1"), text);
        assertTrue(text.contains("capacity_inflight 7"), text);
    }

    @Test
    void escapesLabelValues() {
        Metrics metrics = new Metrics();
        metrics.counter("m_total", "M", "path", "a\"b\nc");
        String text = metrics.render();
        assertTrue(text.contains("path=\"a\\\"b\\nc\""), text);
    }
}
