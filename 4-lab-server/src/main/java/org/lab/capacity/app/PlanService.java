package org.lab.capacity.app;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.engine.CapacityEngine;
import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;
import org.lab.capacity.obs.Metrics;
import org.lab.capacity.util.Hashing;

/**
 * Прикладной сервис расчёта: идемпотентность по содержимому, кэш, очередь,
 * состояния задач и метрики. gRPC-слой не знает ни о Panama, ни о пуле
 * потоков — он работает только с {@link Submission}.
 */
public final class PlanService implements AutoCloseable {

    private final CapacityEngine engine;
    private final EngineExecutor executor;
    private final TaskRegistry registry;
    private final ResultCache cache;
    private final Metrics metrics;
    private final long defaultTimeoutMs;
    private final long maxTimeoutMs;

    public PlanService(CapacityEngine engine,
                       EngineExecutor executor,
                       TaskRegistry registry,
                       ResultCache cache,
                       Metrics metrics,
                       ServerConfig config) {
        this.engine = engine;
        this.executor = executor;
        this.registry = registry;
        this.cache = cache;
        this.metrics = metrics;
        this.defaultTimeoutMs = config.engineTimeoutMs();
        this.maxTimeoutMs = config.maxSyncTimeoutMs();
    }

    /**
     * Ставит расчёт в очередь. При попадании в кэш задача сразу завершается
     * успехом и не занимает воркер.
     */
    public Submission submit(byte[] specYaml, PlanOptions options) {
        String cacheKey = Hashing.sha256Hex(specYaml) + "|" + options.fingerprint();
        PlanOutcome cached = cache.get(cacheKey);
        if (cached != null) {
            PlanTask task = new PlanTask(specYaml, options, cacheKey);
            task.completeCached(cached);
            registry.put(task);
            metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", TaskState.SUCCEEDED.name());
            return new Submission(task, task.future(), true);
        }

        PlanTask task = new PlanTask(specYaml, options, cacheKey);
        registry.put(task);
        metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", TaskState.PENDING.name());

        CompletableFuture<PlanOutcome> execution = executor.submit(() -> runTask(task));
        execution.whenComplete((outcome, failure) -> {
            if (failure != null && !task.isTerminal()) {
                task.failWith(failure);
                metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", task.state().name());
            }
        });
        // Наружу отдаём future задачи: именно его завершают markSucceeded,
        // markFailed и requestCancel, поэтому отмена видна ожидающему потоку.
        return new Submission(task, task.future(), false);
    }

    private PlanOutcome runTask(PlanTask task) throws Exception {
        if (!task.markRunning()) {
            throw new CancellationException("task cancelled before start");
        }
        metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", TaskState.RUNNING.name());
        // Метрика engine_call измеряет только native-вызов, без ожидания в очереди.
        long callStarted = System.nanoTime();
        try {
            PlanOutcome outcome = engine.plan(task.spec(), task.options());
            long nanos = System.nanoTime() - callStarted;
            metrics.duration("capacity_engine_call_duration_seconds", "Engine call duration", nanos);
            metrics.counter("capacity_engine_calls_total", "Engine calls by result", "result", "ok");
            task.markSucceeded(outcome, o -> cache.put(task.cacheKey(), o));
            metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", task.state().name());
            return outcome;
        } catch (EngineException e) {
            long nanos = System.nanoTime() - callStarted;
            metrics.duration("capacity_engine_call_duration_seconds", "Engine call duration", nanos);
            metrics.counter("capacity_engine_calls_total", "Engine calls by result",
                    "result", e.isInvalidInput() ? "invalid" : "error");
            task.markFailed(e);
            metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", task.state().name());
            throw e;
        } catch (RuntimeException e) {
            long nanos = System.nanoTime() - callStarted;
            metrics.duration("capacity_engine_call_duration_seconds", "Engine call duration", nanos);
            metrics.counter("capacity_engine_calls_total", "Engine calls by result", "result", "panic");
            EngineException wrapped = new EngineException(EngineException.CODE_INTERNAL,
                    "engine call failed: " + e);
            task.markFailed(wrapped);
            metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", task.state().name());
            throw wrapped;
        }
    }

    public PlanTask task(UUID id) {
        return registry.get(id);
    }

    /**
     * Отмена через сервис (а не напрямую через задачу): так отмена из очереди
     * попадает в метрику терминальных состояний.
     */
    public PlanTask.CancelOutcome cancel(UUID id) {
        PlanTask task = registry.get(id);
        if (task == null) {
            return null;
        }
        PlanTask.CancelOutcome outcome = task.requestCancel();
        if (outcome.accepted() && outcome.state().isTerminal()) {
            metrics.counter("capacity_tasks_total", "Plan tasks by state", "state", outcome.state().name());
        }
        return outcome;
    }

    public String engineName() {
        return engine.name();
    }

    public String engineVersion() {
        return engine.version();
    }

    public long defaultTimeoutMs() {
        return defaultTimeoutMs;
    }

    public long maxTimeoutMs() {
        return maxTimeoutMs;
    }

    public ResultCache cache() {
        return cache;
    }

    public void shutdown(long graceMs) {
        registry.close();
        cache.close();
        executor.shutdown(graceMs);
    }

    @Override
    public void close() {
        shutdown(0);
    }

    /** Результат постановки задачи: сама задача и будущий результат. */
    public record Submission(PlanTask task, CompletableFuture<PlanOutcome> future, boolean cacheHit) {
    }
}
