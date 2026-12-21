import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lab.queue.ConcurrentQueue;
import org.lab.queue.LinkedQueue;
import org.lab.queue.LockedQueue;
import org.lab.queue.RingQueue;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Единый контракт всех реализаций в однопоточном режиме. */
class QueueContractTest {

    private static Stream<Arguments> queues() {
        Supplier<ConcurrentQueue<Integer>> locked = LockedQueue::new;
        Supplier<ConcurrentQueue<Integer>> linked = LinkedQueue::new;
        Supplier<ConcurrentQueue<Integer>> ring = () -> new RingQueue<>(2048);
        return Stream.of(
                Arguments.of("locked", locked),
                Arguments.of("linked", linked),
                Arguments.of("ring", ring)
        );
    }

    @ParameterizedTest(name = "[{index}] {0}: FIFO order")
    @MethodSource("queues")
    @DisplayName("Элементы извлекаются в порядке вставки")
    void fifoOrder(String name, Supplier<ConcurrentQueue<Integer>> factory) {
        ConcurrentQueue<Integer> queue = factory.get();
        for (int i = 0; i < 1000; i++) {
            assertTrue(queue.offer(i));
        }
        for (int i = 0; i < 1000; i++) {
            assertEquals(i, queue.poll(), name);
        }
        assertNull(queue.poll(), name);
    }

    @ParameterizedTest(name = "[{index}] {0}: empty poll")
    @MethodSource("queues")
    @DisplayName("Извлечение из пустой очереди возвращает null")
    void emptyPollReturnsNull(String name, Supplier<ConcurrentQueue<Integer>> factory) {
        assertNull(factory.get().poll(), name);
    }

    @ParameterizedTest(name = "[{index}] {0}: size")
    @MethodSource("queues")
    @DisplayName("size отражает число элементов в однопоточном режиме")
    void sizeTracksElements(String name, Supplier<ConcurrentQueue<Integer>> factory) {
        ConcurrentQueue<Integer> queue = factory.get();
        assertTrue(queue.isEmpty(), name);
        for (int i = 0; i < 10; i++) {
            queue.offer(i);
            assertEquals(i + 1, queue.size(), name);
        }
        for (int i = 10; i > 0; i--) {
            queue.poll();
            assertEquals(i - 1, queue.size(), name);
        }
        assertTrue(queue.isEmpty(), name);
    }

    @ParameterizedTest(name = "[{index}] {0}: null rejected")
    @MethodSource("queues")
    @DisplayName("null не поддерживается")
    void nullRejected(String name, Supplier<ConcurrentQueue<Integer>> factory) {
        assertThrows(NullPointerException.class, () -> factory.get().offer(null), name);
    }

    @Test
    @DisplayName("Кольцо отклоняет вставку при заполнении")
    void ringRejectsWhenFull() {
        RingQueue<Integer> queue = new RingQueue<>(4);
        for (int i = 1; i <= 4; i++) {
            assertTrue(queue.offer(i));
        }
        assertFalse(queue.offer(5));
        assertEquals(4, queue.size());

        assertEquals(1, queue.poll());
        assertTrue(queue.offer(5));
        assertEquals(List.of(2, 3, 4, 5), drain(queue));
    }

    @Test
    @DisplayName("Кольцо корректно переиспользует слоты после многих кругов")
    void ringWrapsAround() {
        RingQueue<Integer> queue = new RingQueue<>(4);
        for (int i = 0; i < 100; i++) {
            assertTrue(queue.offer(i));
            assertEquals(i, queue.poll());
        }
        assertNull(queue.poll());
    }

    @ParameterizedTest(name = "[{index}] capacity={0}")
    @ValueSource(ints = {0, 1, 3, 6, -4})
    @DisplayName("Некорректная ёмкость кольца отклоняется")
    void ringRejectsInvalidCapacity(int capacity) {
        assertThrows(IllegalArgumentException.class, () -> new RingQueue<>(capacity));
    }

    private static List<Integer> drain(ConcurrentQueue<Integer> queue) {
        List<Integer> values = new java.util.ArrayList<>();
        Integer value;
        while ((value = queue.poll()) != null) {
            values.add(value);
        }
        return values;
    }
}
