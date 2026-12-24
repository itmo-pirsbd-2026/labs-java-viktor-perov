package org.lab.extmem;

import java.io.Closeable;
import java.io.IOException;

/**
 * Поиск по ключу во внешней структуре.
 *
 * <p>Значение возвращается через переиспользуемый массив, чтобы на каждый
 * поиск не создавать объект. Реализации не потокобезопасны: буферы и счётчики
 * у них общие.
 */
public interface KeyIndex extends Closeable {

    /**
     * Найти запись с данным ключом.
     *
     * @param key         искомый ключ
     * @param valueHolder массив длины 1, куда положить значение при успехе
     * @return {@code true}, если ключ найден
     */
    boolean find(long key, long[] valueHolder) throws IOException;

    /** Сколько обращений к файлу сделано с момента открытия. */
    long reads();

    /** Сколько байт прочитано с момента открытия. */
    long bytesRead();

    @Override
    default void close() throws IOException {
    }
}
