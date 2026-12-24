package org.lab.extmem;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Внешняя сортировка фиксированных записей (ключ, значение) по возрастанию
 * пары (ключ, значение).
 *
 * <p>Формат файла — сырые записи по 16 байт: {@code long} ключ и {@code long}
 * значение в big-endian, без заголовка. Длина файла обязана быть кратна 16.
 */
public interface ExternalSorter {

    /**
     * Отсортировать {@code input} в {@code output}. Временные серии пишутся
     * рядом с {@code output} и удаляются после завершения.
     */
    SortStats sort(Path input, Path output, SortConfig config) throws IOException;
}
