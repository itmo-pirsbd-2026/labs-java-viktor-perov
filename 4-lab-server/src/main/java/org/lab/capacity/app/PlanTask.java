package org.lab.capacity.app;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;

/**
 * Одна задача расчёта: вход, опции, состояние и будущий результат.
 *
 * <p>Переходы состояний выполняются через CAS. Отмена кооперативная: уже
 * запущенный нативный вызов не прерывается, но его результат не публикуется.
 */
public final class PlanTask {

    private final UUID id = UUID.randomUUID();
    private final byte[] spec;
    private final PlanOptions options;
    private final String cacheKey;
    private final Instant submittedAt = Instant.now();
    private final AtomicReference<TaskState> state = new AtomicReference<>(TaskState.PENDING);
    private final CompletableFuture<PlanOutcome> future = new CompletableFuture<>();

    private volatile Instant startedAt;
    private volatile Instant finishedAt;
    private volatile String resultJson;
    private volatile long elapsedMs;
    private volatile Throwable failure;
    private volatile boolean cancelRequested;

    public PlanTask(byte[] spec, PlanOptions options, String cacheKey) {
        this.spec = spec;
        this.options = options;
        this.cacheKey = cacheKey;
    }

    public UUID id() {
        return id;
    }

    public byte[] spec() {
        return spec;
    }

    public PlanOptions options() {
        return options;
    }

    public String cacheKey() {
        return cacheKey;
    }

    public Instant submittedAt() {
        return submittedAt;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public String resultJson() {
        return resultJson;
    }

    public long elapsedMs() {
        return elapsedMs;
    }

    public Throwable failure() {
        return failure;
    }

    public EngineException error() {
        return failure instanceof EngineException engineFailure ? engineFailure : null;
    }

    public TaskState state() {
        return state.get();
    }

    public boolean isTerminal() {
        return state.get().isTerminal();
    }

    public CompletableFuture<PlanOutcome> future() {
        return future;
    }

    /** PENDING → RUNNING; false, если задачу успели отменить. */
    public boolean markRunning() {
        if (state.compareAndSet(TaskState.PENDING, TaskState.RUNNING)) {
            startedAt = Instant.now();
            return true;
        }
        return false;
    }

    /**
     * Публикует успешный результат. Возвращает true, если задача перешла в
     * SUCCEEDED. {@code beforeComplete} вызывается до завершения future — так
     * кэш успевает заполниться раньше, чем клиент увидит ответ и повторит
     * запрос.
     */
    public boolean markSucceeded(PlanOutcome outcome, java.util.function.Consumer<PlanOutcome> beforeComplete) {
        if (cancelRequested) {
            transitionTo(TaskState.CANCELLED, TaskState.RUNNING, TaskState.CANCELLING);
            finish();
            future.completeExceptionally(new CancellationException("task cancelled"));
            return false;
        }
        // Payload публикуется до терминального состояния: читатель, увидевший
        // SUCCEEDED, гарантированно увидит и результат (volatile happens-before).
        resultJson = outcome.json();
        elapsedMs = outcome.elapsedMs();
        if (!transitionTo(TaskState.SUCCEEDED, TaskState.RUNNING, TaskState.CANCELLING)) {
            resultJson = null;
            elapsedMs = 0;
            return false;
        }
        if (beforeComplete != null) {
            beforeComplete.accept(outcome);
        }
        finish();
        future.complete(outcome);
        return true;
    }

    public void markFailed(EngineException failure) {
        failWith(failure);
    }

    /**
     * Завершает задачу ошибкой. Разрешено из PENDING (например, задача
     * отклонена переполненной очередью) и из RUNNING/CANCELLING. Наружу
     * публикуется исходное исключение, чтобы gRPC-слой мог отличить overload от
     * 500, а GET-статус — показать корректный код.
     */
    public void failWith(Throwable cause) {
        if (cancelRequested) {
            transitionTo(TaskState.CANCELLED, TaskState.PENDING, TaskState.RUNNING, TaskState.CANCELLING);
            failure = cause;
            finish();
            future.completeExceptionally(new CancellationException("task cancelled"));
            return;
        }
        // Ошибка публикуется до FAILED, чтобы GET не увидел FAILED без причины.
        failure = cause;
        if (transitionTo(TaskState.FAILED, TaskState.PENDING, TaskState.RUNNING, TaskState.CANCELLING)) {
            finish();
            future.completeExceptionally(cause);
        } else {
            failure = null;
        }
    }

    /** Немедленная публикация результата из кэша (до постановки в очередь). */
    public void completeCached(PlanOutcome outcome) {
        resultJson = outcome.json();
        elapsedMs = outcome.elapsedMs();
        state.set(TaskState.SUCCEEDED);
        finish();
        future.complete(outcome);
    }

    /**
     * Запрашивает отмену. PENDING отменяется сразу; RUNNING переходит в
     * CANCELLING и будет отменён по завершении нативного вызова.
     */
    public CancelOutcome requestCancel() {
        while (true) {
            TaskState current = state.get();
            if (current.isTerminal()) {
                return new CancelOutcome(false, current);
            }
            if (current == TaskState.PENDING) {
                if (state.compareAndSet(TaskState.PENDING, TaskState.CANCELLED)) {
                    finish();
                    future.completeExceptionally(new CancellationException("task cancelled"));
                    return new CancelOutcome(true, TaskState.CANCELLED);
                }
                continue;
            }
            if (current == TaskState.RUNNING) {
                cancelRequested = true;
                if (state.compareAndSet(TaskState.RUNNING, TaskState.CANCELLING)) {
                    return new CancelOutcome(true, TaskState.CANCELLING);
                }
                continue;
            }
            // CANCELLING — отмена уже запрошена.
            return new CancelOutcome(true, TaskState.CANCELLING);
        }
    }

    private boolean transitionTo(TaskState target, TaskState... allowedFrom) {
        for (TaskState from : allowedFrom) {
            if (state.compareAndSet(from, target)) {
                return true;
            }
        }
        return false;
    }

    private void finish() {
        finishedAt = Instant.now();
    }

    public record CancelOutcome(boolean accepted, TaskState state) {
    }
}
