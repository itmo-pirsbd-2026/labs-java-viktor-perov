package org.lab.queue;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Objects;

/**
 * Ограниченная lock-free очередь: кольцевой буфер на {@code 2^n} слотов.
 *
 * <p>Алгоритм Дмитрия Вьюкова (bounded MPMC). Вставка занимает позицию CAS-ом
 * на {@code tail}, затем пишет элемент и публикует номер круга в
 * {@code sequence} слота. Извлечение CAS-ом сдвигает {@code head} и «освобождает»
 * слот, записывая в {@code sequence} номер следующего круга.
 *
 * <p>В отличие от {@link LinkedQueue} здесь нет узла на каждую вставку: массивы
 * слотов и sequence создаются один раз. В установившемся режиме операции не
 * аллоцируют память, а размер вычисляется из двух счётчиков, без общего
 * инкремента на каждой операции.
 *
 * <p>Ёмкость фиксирована. Когда очередь заполнена, {@link #offer} возвращает
 * {@code false}.
 */
public final class RingQueue<E> implements ConcurrentQueue<E> {

    private static final VarHandle SEQUENCE = MethodHandles.arrayElementVarHandle(long[].class);
    private static final VarHandle SLOT = MethodHandles.arrayElementVarHandle(Object[].class);

    private final Object[] slots;
    private final long[] sequences;
    private final int mask;
    private final PaddedAtomics.Long head = new PaddedAtomics.Long();
    private final PaddedAtomics.Long tail = new PaddedAtomics.Long();

    /**
     * @param capacity ёмкость, степень двойки не меньше 2
     */
    public RingQueue(int capacity) {
        if (capacity < 2 || Integer.bitCount(capacity) != 1) {
            throw new IllegalArgumentException("capacity must be a power of two >= 2: " + capacity);
        }
        this.slots = new Object[capacity];
        this.sequences = new long[capacity];
        for (int i = 0; i < capacity; i++) {
            // Позиция i свободна, когда sequence[i] == i.
            sequences[i] = i;
        }
        this.mask = capacity - 1;
    }

    public int capacity() {
        return mask + 1;
    }

    @Override
    public boolean offer(E value) {
        Objects.requireNonNull(value, "value");
        while (true) {
            long pos = tail.get();
            int slot = (int) pos & mask;
            long seq = (long) SEQUENCE.getAcquire(sequences, slot);
            long diff = seq - pos;
            if (diff == 0L) {
                // Слот свободен именно под эту позицию: занимаем её.
                if (tail.compareAndSet(pos, pos + 1)) {
                    SLOT.setRelease(slots, slot, value);
                    // release: элемент станет виден тому, кто увидит sequence.
                    SEQUENCE.setRelease(sequences, slot, pos + 1);
                    return true;
                }
                continue;
            }
            if (diff < 0L) {
                // Слот ещё хранит элемент прошлого круга. Если потребитель уже
                // сдвинул head, он вот-вот освободит слот: это не «полно», а
                // переходное состояние. Возвращать false здесь нельзя — по
                // контракту false значит «нет места», и вызывающий вправе
                // отбросить элемент.
                long headPos = head.get();
                if (headPos > pos - (mask + 1)) {
                    Thread.onSpinWait();
                    continue;
                }
                return false;
            }
            // Позицию только что занял другой поток — перечитываем tail.
            Thread.onSpinWait();
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public E poll() {
        while (true) {
            long pos = head.get();
            int slot = (int) pos & mask;
            long seq = (long) SEQUENCE.getAcquire(sequences, slot);
            long diff = seq - (pos + 1);
            if (diff == 0L) {
                // Элемент опубликован: забираем позицию себе.
                if (head.compareAndSet(pos, pos + 1)) {
                    E value = (E) SLOT.getAcquire(slots, slot);
                    // Слот переходит следующему кругу: producer этой позиции
                    // будет ждать sequence == pos + capacity.
                    SLOT.setRelease(slots, slot, null);
                    SEQUENCE.setRelease(sequences, slot, pos + 1 + mask);
                    return value;
                }
                continue;
            }
            if (diff < 0L) {
                // Элемент ещё не записан (или очередь пуста).
                return null;
            }
            Thread.onSpinWait();
        }
    }

    @Override
    public int size() {
        long headPos = head.get();
        long tailPos = tail.get();
        long current = tailPos - headPos;
        if (current <= 0L) {
            return 0;
        }
        int capacity = mask + 1;
        return current > capacity ? capacity : (int) current;
    }
}
