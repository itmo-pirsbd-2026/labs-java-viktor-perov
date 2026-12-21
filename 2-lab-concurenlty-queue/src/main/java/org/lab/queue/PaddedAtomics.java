package org.lab.queue;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Атомики с ручной набивкой под размер cache line.
 *
 * <p>Поля-пустышки не дают соседним горячим переменным попасть в одну линию:
 * иначе CAS одного потока инвалидирует линию, которую читает другой, и
 * throughput падает задолго до насыщения ядер.
 *
 * <p>HotSpot размещает поля подкласса после полей суперкласса, поэтому значение
 * {@code AtomicLong} или {@code AtomicReference} оказывается в начале объекта,
 * а набивка — после него. Это деталь реализации HotSpot, а не гарантия
 * спецификации JVM: на другой VM набивка может не дать эффекта.
 */
final class PaddedAtomics {

    private PaddedAtomics() {
    }

    static final class Long extends AtomicLong {
        private long p1;
        private long p2;
        private long p3;
        private long p4;
        private long p5;
        private long p6;
        private long p7;

        Long() {
            super();
        }
    }

    static final class Reference<T> extends AtomicReference<T> {
        private long p1;
        private long p2;
        private long p3;
        private long p4;
        private long p5;
        private long p6;
        private long p7;

        Reference(T initial) {
            super(initial);
        }
    }
}
