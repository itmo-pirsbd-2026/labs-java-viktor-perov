package org.lab.queue;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Базовая реализация: одна общая блокировка на всю очередь.
 *
 * <p>Обычный {@link ArrayDeque} под {@link ReentrantLock}. Операции корректны,
 * но при contention все потоки выстраиваются за одним монитором, а критическая
 * секция остаётся занятой на всё время работы с деком.
 */
public final class LockedQueue<E> implements ConcurrentQueue<E> {

    private final ReentrantLock lock = new ReentrantLock();
    private final ArrayDeque<E> items = new ArrayDeque<>();

    @Override
    public boolean offer(E value) {
        Objects.requireNonNull(value, "value");
        lock.lock();
        try {
            items.addLast(value);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public E poll() {
        lock.lock();
        try {
            return items.pollFirst();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int size() {
        lock.lock();
        try {
            return items.size();
        } finally {
            lock.unlock();
        }
    }
}
