package org.lab.capacity.obs;

import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/**
 * Минимальный реестр метрик в формате Prometheus text exposition.
 *
 * <p>Метки должны иметь низкую кардинальность: gRPC-метод передаётся
 * стабильным именем RPC, а не сырым путём.
 */
public final class Metrics {

    private final Map<String, CounterFamily> counters = new ConcurrentHashMap<>();
    private final Map<String, DurationFamily> durations = new ConcurrentHashMap<>();
    private final Map<String, Gauge> gauges = new ConcurrentHashMap<>();

    public void counter(String name, String help, String... labelPairs) {
        CounterFamily family = counters.computeIfAbsent(name, n -> new CounterFamily(n, help));
        family.children.computeIfAbsent(labels(labelPairs), k -> new LongAdder()).increment();
    }

    public void duration(String name, String help, long nanos, String... labelPairs) {
        DurationFamily family = durations.computeIfAbsent(name, n -> new DurationFamily(n, help));
        DurationChild child = family.children.computeIfAbsent(labels(labelPairs), k -> new DurationChild());
        child.count.increment();
        child.sumNanos.add(Math.max(0, nanos));
    }

    public void gauge(String name, String help, LongSupplier supplier) {
        gauges.put(name, new Gauge(name, help, supplier));
    }

    public String render() {
        StringBuilder out = new StringBuilder(2_048);

        for (Map.Entry<String, CounterFamily> entry : new TreeMap<>(counters).entrySet()) {
            CounterFamily family = entry.getValue();
            out.append("# HELP ").append(family.name).append(' ').append(family.help).append('\n');
            out.append("# TYPE ").append(family.name).append(" counter\n");
            for (Map.Entry<String, LongAdder> e : new TreeMap<>(family.children).entrySet()) {
                out.append(family.name).append(e.getKey()).append(' ').append(e.getValue().sum()).append('\n');
            }
        }

        for (Map.Entry<String, DurationFamily> entry : new TreeMap<>(durations).entrySet()) {
            DurationFamily family = entry.getValue();
            out.append("# HELP ").append(family.name).append(' ').append(family.help).append('\n');
            out.append("# TYPE ").append(family.name).append(" summary\n");
            for (Map.Entry<String, DurationChild> e : new TreeMap<>(family.children).entrySet()) {
                out.append(family.name).append("_sum").append(e.getKey()).append(' ')
                        .append(e.getValue().sumNanos.sum() / 1_000_000_000.0).append('\n');
                out.append(family.name).append("_count").append(e.getKey()).append(' ')
                        .append(e.getValue().count.sum()).append('\n');
            }
        }

        for (Gauge gauge : gauges.values().stream().sorted(Comparator.comparing(Gauge::name)).toList()) {
            out.append("# HELP ").append(gauge.name()).append(' ').append(gauge.help()).append('\n');
            out.append("# TYPE ").append(gauge.name()).append(" gauge\n");
            out.append(gauge.name()).append(' ').append(gauge.supplier().getAsLong()).append('\n');
        }
        return out.toString();
    }

    private static String labels(String... pairs) {
        if (pairs == null || pairs.length == 0) {
            return "";
        }
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("label pairs must be key/value");
        }
        TreeMap<String, String> sorted = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            sorted.put(pairs[i], pairs[i + 1]);
        }
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            out.append(e.getKey()).append("=\"").append(escape(e.getValue())).append('"');
        }
        return out.append('}').toString();
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static final class CounterFamily {
        private final String name;
        private final String help;
        private final Map<String, LongAdder> children = new ConcurrentHashMap<>();

        private CounterFamily(String name, String help) {
            this.name = name;
            this.help = help;
        }
    }

    private static final class DurationFamily {
        private final String name;
        private final String help;
        private final Map<String, DurationChild> children = new ConcurrentHashMap<>();

        private DurationFamily(String name, String help) {
            this.name = name;
            this.help = help;
        }
    }

    private static final class DurationChild {
        private final LongAdder count = new LongAdder();
        private final LongAdder sumNanos = new LongAdder();
    }

    private record Gauge(String name, String help, LongSupplier supplier) {
    }
}
