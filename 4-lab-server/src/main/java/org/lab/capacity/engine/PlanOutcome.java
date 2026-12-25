package org.lab.capacity.engine;

/**
 * Результат успешного расчёта: JSON-отчёт движка и время выполнения внутри
 * нативного кода.
 */
public record PlanOutcome(String json, long elapsedMs) {
}
