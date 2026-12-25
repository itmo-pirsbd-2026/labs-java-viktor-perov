package org.lab.capacity.engine;

/**
 * Параметры одного расчёта ёмкости. Значения напрямую отображаются в C-структуру
 * {@code cap_options}; поля {@code runs}/{@code episodes}/{@code microCpu}
 * зарезервированы под полный конвейер (Docker + RL), {@code timeoutSec} —
 * дедлайн native-расчёта (0 = без таймаута).
 */
public record PlanOptions(int mode, boolean dryRun, int runs, int episodes, int microCpu, double timeoutSec) {

    public static final int MODE_ANALYTIC = 0;
    public static final int MODE_FULL = 1;

    public PlanOptions {
        if (mode != MODE_ANALYTIC && mode != MODE_FULL) {
            throw new IllegalArgumentException("unknown mode: " + mode);
        }
        if (runs < 0 || episodes < 0 || microCpu < 0) {
            throw new IllegalArgumentException("negative option value");
        }
        if (timeoutSec < 0) {
            throw new IllegalArgumentException("negative timeout");
        }
    }

    /** Аналитический dry-run: без Docker и внешних сервисов. */
    public static PlanOptions analytic() {
        return new PlanOptions(MODE_ANALYTIC, true, 0, 0, 2, 0.0);
    }

    /**
     * Ключ для кэша результатов. Время ожидания в ключ не входит: оно не
     * влияет на сам расчёт.
     */
    public String fingerprint() {
        return mode + "|" + (dryRun ? 1 : 0) + "|" + runs + "|" + episodes + "|" + microCpu;
    }
}
