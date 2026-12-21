package org.lab.queue;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Objects;

/**
 * Неограниченная lock-free очередь Майкла — Скотта.
 *
 * <p>Голова и хвост — атомарные ссылки на узлы. Вставка публикует новый узел
 * одним CAS в {@code next} предыдущего хвоста. Извлечение забирает элемент
 * CAS-ом по полю {@code item} узла. Оба указателя двигаются лениво: {@code tail}
 * подтягивается только потоком, которому пришлось идти по списку, а {@code head}
 * — только если извлекался не первый узел. Поток, увидевший чужую
 * незавершённую операцию, помогает её закончить, поэтому блокировок нет.
 *
 * <p>На каждую вставку создаётся новый {@link Node}. {@link #size()} обходит
 * список, как в {@link java.util.concurrent.ConcurrentLinkedQueue}.
 */
public final class LinkedQueue<E> implements ConcurrentQueue<E> {

    private static final VarHandle NEXT;
    private static final VarHandle ITEM;

    static {
        try {
            NEXT = MethodHandles.lookup().findVarHandle(Node.class, "next", Node.class);
            ITEM = MethodHandles.lookup().findVarHandle(Node.class, "item", Object.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static final class Node<E> {
        /**
         * Запись идёт до публикации узла через volatile {@code next}; чтение и
         * CAS в {@code null} при извлечении тоже атомарны. Именно CAS по полю
         * узла, а не по общей {@code head}, разносит contention потребителей.
         */
        volatile E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final PaddedAtomics.Reference<Node<E>> head;
    private final PaddedAtomics.Reference<Node<E>> tail;

    public LinkedQueue() {
        Node<E> dummy = new Node<>(null);
        this.head = new PaddedAtomics.Reference<>(dummy);
        this.tail = new PaddedAtomics.Reference<>(dummy);
    }

    @Override
    public boolean offer(E value) {
        Objects.requireNonNull(value, "value");
        Node<E> node = new Node<>(value);
        for (Node<E> t = tail.get(), p = t; ; ) {
            Node<E> next = p.next;
            if (next == null) {
                if (NEXT.compareAndSet(p, null, node)) {
                    // Хвост двигаем только если пришлось идти от старого tail.
                    // В обычном случае p == t, и лишний CAS на общей линии
                    // только мешает: узел уже опубликован через next.
                    if (p != t) {
                        tail.compareAndSet(t, node);
                    }
                    return true;
                }
            } else {
                // tail отстал; идём по списку, хвост подтянется при вставке
                // (p != t) или следующим потоком.
                p = next;
            }
        }
    }

    @Override
    public E poll() {
        Node<E> h = head.get();
        Node<E> p = h;
        for (;;) {
            E value = p.item;
            if (value != null && ITEM.compareAndSet(p, value, null)) {
                // Элемент забран. head двигаем лениво: если p — не текущая
                // голова, сдвигаем указатель, иначе это сделает следующий
                // читатель. Так общая head реже становится горячей точкой.
                if (p != h) {
                    Node<E> next = p.next;
                    head.compareAndSet(h, next != null ? next : p);
                }
                return value;
            }
            Node<E> next = p.next;
            if (next == null) {
                // Дошли до конца: либо пусто, либо head отстал.
                if (p != h) {
                    head.compareAndSet(h, p);
                }
                return null;
            }
            p = next;
        }
    }

    /**
     * Обход списка, как в {@link java.util.concurrent.ConcurrentLinkedQueue}:
     * счётчик на каждую операцию стоил бы отдельной горячей cache line.
     */
    @Override
    public int size() {
        int count = 0;
        for (Node<E> node = head.get(); node != null; node = node.next) {
            if (node.item != null) {
                count++;
            }
        }
        return count;
    }

    @Override
    public boolean isEmpty() {
        // head может отставать: идём по списку и пропускаем уже забранные
        // узлы (item == null), как это делает size(). Иначе isEmpty мог бы
        // сказать «не пусто» про узел, элемент которого уже забрал другой
        // потребитель, но head ещё не сдвинулся.
        for (Node<E> p = head.get(); p != null; p = p.next) {
            if (p.item != null) {
                return false;
            }
        }
        return true;
    }
}
