package org.lab.extmem;

/**
 * Детерминированная генерация уникальных ключей, разбросанных по всему
 * диапазону {@code long}.
 *
 * <p>Умножение на нечётную константу — биекция по модулю 2^64, поэтому
 * {@code key(i)} уникален для {@code i} из {@code [0, n)} и выглядит как
 * случайный. Это позволяет тестам и бенчмаркам генерировать «отсутствующий»
 * ключ: достаточно взять индекс за пределами {@code n}.
 */
public final class RecordKeys {

    /** Нечётная константа, обратная золотому сечению (дробная часть). */
    public static final long MULTIPLIER = 0x9E3779B97F4A7C15L;

    private RecordKeys() {
    }

    public static long key(long index) {
        return index * MULTIPLIER;
    }
}
