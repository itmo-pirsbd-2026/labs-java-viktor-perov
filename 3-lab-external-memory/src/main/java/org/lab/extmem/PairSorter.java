package org.lab.extmem;

/**
 * Сортировка пар (ключ, значение), разложенных по двум параллельным массивам.
 *
 * <p>Нужна на фазе генерации серий: массив записей уже прочитан куском, и его
 * надо отсортировать без создания объектов и без боксинга. Реализован
 * трёхпутевой quicksort (устойчив к множеству одинаковых ключей) с
 * median-of-three и вставками на маленьких отрезках. Явный стек ограничивает
 * глубину рекурсии логарифмом, поэтому враждебные данные не роняют стек.
 */
public final class PairSorter {

    private static final int INSERTION_THRESHOLD = 16;

    private PairSorter() {
    }

    /** Отсортировать отрезок [from, to) по паре (ключ, значение). */
    public static void sort(long[] keys, long[] values, int from, int to) {
        if (to - from < 2) {
            return;
        }
        int[] stack = new int[64];
        int top = 0;
        stack[top++] = from;
        stack[top++] = to;

        while (top > 0) {
            int hi = stack[--top];
            int lo = stack[--top];
            while (hi - lo > INSERTION_THRESHOLD) {
                int pivotIndex = medianOfThree(keys, values, lo, (lo + hi) >>> 1, hi - 1);
                long pivotKey = keys[pivotIndex];
                long pivotValue = values[pivotIndex];

                int lt = lo;
                int i = lo;
                int gt = hi - 1;
                while (i <= gt) {
                    int cmp = compare(keys[i], values[i], pivotKey, pivotValue);
                    if (cmp < 0) {
                        swap(keys, values, lt++, i++);
                    } else if (cmp > 0) {
                        swap(keys, values, i, gt--);
                    } else {
                        i++;
                    }
                }

                // Рекурсию заменяем циклом: в стек уходит больший отрезок,
                // меньший обрабатывается на следующей итерации.
                if (lt - lo < hi - (gt + 1)) {
                    stack[top++] = gt + 1;
                    stack[top++] = hi;
                    hi = lt;
                } else {
                    stack[top++] = lo;
                    stack[top++] = lt;
                    lo = gt + 1;
                }
            }
            insertionSort(keys, values, lo, hi);
        }
    }

    /** Упорядочить три позиции и вернуть индекс медианы. */
    private static int medianOfThree(long[] keys, long[] values, int a, int b, int c) {
        if (compare(keys[a], values[a], keys[b], values[b]) > 0) {
            swap(keys, values, a, b);
        }
        if (compare(keys[b], values[b], keys[c], values[c]) > 0) {
            swap(keys, values, b, c);
        }
        if (compare(keys[a], values[a], keys[b], values[b]) > 0) {
            swap(keys, values, a, b);
        }
        return b;
    }

    private static void insertionSort(long[] keys, long[] values, int lo, int hi) {
        for (int i = lo + 1; i < hi; i++) {
            long key = keys[i];
            long value = values[i];
            int j = i - 1;
            while (j >= lo && compare(keys[j], values[j], key, value) > 0) {
                keys[j + 1] = keys[j];
                values[j + 1] = values[j];
                j--;
            }
            keys[j + 1] = key;
            values[j + 1] = value;
        }
    }

    private static int compare(long keyA, long valueA, long keyB, long valueB) {
        return RecordOrder.compare(keyA, valueA, keyB, valueB);
    }

    private static void swap(long[] keys, long[] values, int i, int j) {
        long key = keys[i];
        long value = values[i];
        keys[i] = keys[j];
        values[i] = values[j];
        keys[j] = key;
        values[j] = value;
    }
}
