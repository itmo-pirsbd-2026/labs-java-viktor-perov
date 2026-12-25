package org.lab.capacity.engine;

import java.nio.charset.StandardCharsets;

import org.lab.capacity.util.Hashing;

/**
 * Детерминированная заглушка движка для 4-й лабораторной. Возвращает
 * правдоподобный отчёт без Go/Panama/Docker, чтобы gRPC-сервер, очередь,
 * кэш, метрики и CI можно было проверять независимо от реального движка.
 *
 * <p>Реальная интеграция (c-shared + Panama) живёт в ветке course-work.
 */
public final class StubCapacityEngine implements CapacityEngine {

    @Override
    public String version() {
        return "stub-capacity/0.1";
    }

    @Override
    public String name() {
        return "stub";
    }

    @Override
    public PlanOutcome plan(byte[] specYaml, PlanOptions options) throws EngineException {
        String text = new String(specYaml, StandardCharsets.UTF_8);
        if (!text.contains("apiVersion:") || !text.contains("kind: CapacitySpec")) {
            throw new EngineException(EngineException.CODE_INVALID_INPUT,
                    "stub engine: expected apiVersion and kind: CapacitySpec");
        }
        String hash = Hashing.sha256Hex(specYaml);
        int mode = options == null ? PlanOptions.MODE_ANALYTIC : options.mode();
        String vector = "{\"vcpu\":4,\"ram_mb\":8192,\"disk_gb\":200,"
                + "\"disk_iops\":6000,\"disk_throughput_mbps\":120.0,"
                + "\"wal_rate_mbs\":12.0}";
        String json = "{\"api_version\":\"stub-capacity/v1\","
                + "\"kind\":\"CapacitySpec\","
                + "\"input_hash\":\"" + hash + "\","
                + "\"mode\":" + mode + ","
                + "\"per_node_resources\":" + vector + ","
                + "\"final_vector\":" + vector + ","
                + "\"recommended\":" + vector + ","
                + "\"note\":\"stub engine; real Panama integration lives in course-work\"}";
        return new PlanOutcome(json, 1);
    }
}
