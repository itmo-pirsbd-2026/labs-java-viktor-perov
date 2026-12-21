package org.lab.queue.bench;

import org.lab.queue.ConcurrentQueue;

/** Общие данные бенчмарков: значения без аллокаций и предзаполнение. */
final class BenchSupport {

    /**
     * {@link Integer} от 0 до 127 кешируются JVM, поэтому полезная нагрузка
     * бенчмарка не создаёт мусора и в аллокациях видна только сама очередь.
     */
    static final Integer[] VALUES = new Integer[128];

    static {
        for (int i = 0; i < VALUES.length; i++) {
            VALUES[i] = i;
        }
    }

    private BenchSupport() {
    }

    static void prefill(ConcurrentQueue<Integer> queue, int count) {
        for (int i = 0; i < count; i++) {
            if (!queue.offer(VALUES[i & 127])) {
                throw new IllegalStateException("queue is too small: " + count);
            }
        }
    }
}
