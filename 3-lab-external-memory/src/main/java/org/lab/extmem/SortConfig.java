package org.lab.extmem;

/**
 * Параметры внешней сортировки.
 *
 * @param memoryBudgetBytes сколько памяти отведено на буфер сортировки;
 *                           из него считается число записей в серии
 * @param fanIn              сколько серий сливать за один проход (2 — обычное
 *                           двухпутевое слияние)
 * @param ioBufferBytes      размер буфера на каждую серию при слиянии
 * @param runStrategy        как строить начальные серии
 */
public record SortConfig(long memoryBudgetBytes, int fanIn, int ioBufferBytes, RunStrategy runStrategy) {

    public static final int RECORD_BYTES = 16;

    public SortConfig {
        if (memoryBudgetBytes < RECORD_BYTES) {
            throw new IllegalArgumentException("memory budget is smaller than one record: " + memoryBudgetBytes);
        }
        if (fanIn < 2) {
            throw new IllegalArgumentException("fan-in must be at least 2: " + fanIn);
        }
        if (ioBufferBytes < RECORD_BYTES) {
            throw new IllegalArgumentException("io buffer is smaller than one record: " + ioBufferBytes);
        }
        if (runStrategy == null) {
            throw new IllegalArgumentException("run strategy is required");
        }
    }

    /** Разумные значения по умолчанию: 64 МБ, 64-путевое слияние, буфер 1 МБ. */
    public static SortConfig defaults() {
        return new SortConfig(64L << 20, 64, 1 << 20, RunStrategy.IN_MEMORY_SORT);
    }

    public SortConfig withMemoryBudgetBytes(long bytes) {
        return new SortConfig(bytes, fanIn, ioBufferBytes, runStrategy);
    }

    public SortConfig withFanIn(int value) {
        return new SortConfig(memoryBudgetBytes, value, ioBufferBytes, runStrategy);
    }

    public SortConfig withIoBufferBytes(int bytes) {
        return new SortConfig(memoryBudgetBytes, fanIn, bytes, runStrategy);
    }

    public SortConfig withRunStrategy(RunStrategy value) {
        return new SortConfig(memoryBudgetBytes, fanIn, ioBufferBytes, value);
    }

    /** Сколько записей помещается в буфер генерации серий. */
    public int recordsPerRunBuffer() {
        long records = memoryBudgetBytes / RECORD_BYTES;
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE - 8, records));
    }
}
