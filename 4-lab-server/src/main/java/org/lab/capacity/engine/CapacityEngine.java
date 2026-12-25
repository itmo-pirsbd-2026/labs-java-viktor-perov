package org.lab.capacity.engine;

/**
 * Порт движка расчёта ёмкости. Реализация может быть нативной (Panama) или
 * удалённой (например, gRPC-адаптер) — сервисный слой от этого не зависит.
 */
public interface CapacityEngine extends AutoCloseable {

    /** Версия движка для /v1/version и метрик. */
    String version();

    /**
     * Выполняет расчёт. Реализация может блокировать вызывающий поток, поэтому
     * вызывать её разрешено только из ограниченного пула platform-потоков.
     */
    PlanOutcome plan(byte[] specYaml, PlanOptions options) throws EngineException;

    /** Короткое имя реализации для метрик и логов. */
    default String name() {
        return getClass().getSimpleName();
    }

    @Override
    default void close() {
        // Библиотека загружается на всё время жизни процесса; освобождать нечего.
    }
}
