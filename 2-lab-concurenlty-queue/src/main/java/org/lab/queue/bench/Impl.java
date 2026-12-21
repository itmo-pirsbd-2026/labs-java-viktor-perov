package org.lab.queue.bench;

import org.lab.queue.ConcurrentQueue;
import org.lab.queue.LinkedQueue;
import org.lab.queue.LockedQueue;
import org.lab.queue.RingQueue;

/** Реализации, между которыми сравнивают бенчмарки и нагрузочный стенд. */
public enum Impl {
    LOCKED,
    LINKED,
    RING;

    public <E> ConcurrentQueue<E> create(int capacity) {
        return switch (this) {
            case LOCKED -> new LockedQueue<>();
            case LINKED -> new LinkedQueue<>();
            case RING -> new RingQueue<>(capacity);
        };
    }
}
