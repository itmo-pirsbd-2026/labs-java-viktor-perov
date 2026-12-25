package org.lab.capacity.app;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Хранилище задач с TTL и ограничением размера. Завершённые задачи живут
 * {@code ttlMs} и затем удаляются фоновым sweeper'ом; {@link #get} также
 * проверяет TTL, чтобы клиент не увидел просроченную задачу.
 */
public final class TaskRegistry implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(TaskRegistry.class.getName());
    private static final long SWEEP_PERIOD_SECONDS = 30;

    private final Map<UUID, PlanTask> tasks = new ConcurrentHashMap<>();
    private final long ttlMs;
    private final int maxTasks;
    private final ScheduledExecutorService sweeper;

    public TaskRegistry(long ttlMs, int maxTasks) {
        if (ttlMs <= 0 || maxTasks <= 0) {
            throw new IllegalArgumentException("invalid task registry configuration");
        }
        this.ttlMs = ttlMs;
        this.maxTasks = maxTasks;
        this.sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "capacity-task-sweeper");
            thread.setDaemon(true);
            return thread;
        });
        this.sweeper.scheduleAtFixedRate(this::sweep, SWEEP_PERIOD_SECONDS, SWEEP_PERIOD_SECONDS, TimeUnit.SECONDS);
    }

    public void put(PlanTask task) {
        // Ограничение размера применяет фоновый sweeper: горячий путь не должен
        // сканировать весь реестр на каждый запрос.
        tasks.put(task.id(), task);
    }

    public PlanTask get(UUID id) {
        PlanTask task = tasks.get(id);
        if (task == null) {
            return null;
        }
        if (isExpired(task, Instant.now())) {
            tasks.remove(id, task);
            return null;
        }
        return task;
    }

    public void remove(UUID id) {
        tasks.remove(id);
    }

    public int size() {
        return tasks.size();
    }

    @Override
    public void close() {
        sweeper.shutdownNow();
    }

    private void sweep() {
        Instant now = Instant.now();
        for (Map.Entry<UUID, PlanTask> entry : tasks.entrySet()) {
            if (isExpired(entry.getValue(), now)) {
                tasks.remove(entry.getKey(), entry.getValue());
            }
        }
        while (tasks.size() > maxTasks && evictOneTerminal()) {
            // удаляем самые старые завершённые задачи
        }
    }

    private boolean isExpired(PlanTask task, Instant now) {
        Instant finished = task.finishedAt();
        return finished != null
                && task.isTerminal()
                && Duration.between(finished, now).toMillis() > ttlMs;
    }

    private boolean evictOneTerminal() {
        PlanTask oldest = null;
        for (PlanTask task : tasks.values()) {
            if (!task.isTerminal()) {
                continue;
            }
            if (oldest == null || compareFinished(task, oldest) < 0) {
                oldest = task;
            }
        }
        if (oldest == null) {
            LOG.log(System.Logger.Level.WARNING,
                    "task registry reached {0} entries and has no terminal task to evict", maxTasks);
            return false;
        }
        tasks.remove(oldest.id(), oldest);
        return true;
    }

    private static int compareFinished(PlanTask left, PlanTask right) {
        return Comparator.nullsFirst(Comparator.<Instant>naturalOrder())
                .compare(left.finishedAt(), right.finishedAt());
    }
}
