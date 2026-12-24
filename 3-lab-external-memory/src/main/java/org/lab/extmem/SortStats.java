package org.lab.extmem;

/**
 * Что удалось измерить во время одной сортировки.
 *
 * @param records      сколько записей отсортировано
 * @param runs         сколько начальных серий получилось
 * @param mergePasses  сколько проходов слияния выполнено
 * @param bytesRead    сколько байт прочитано из файлов (включая временные)
 * @param bytesWritten сколько байт записано в файлы (включая временные)
 * @param ioReads      сколько вызовов чтения дошло до файла
 * @param ioWrites     сколько вызовов записи дошло до файла
 * @param tempPeakBytes пик одновременно занимаемого места во временных сериях
 * @param elapsedNanos всё время сортировки
 */
public record SortStats(
        long records,
        int runs,
        int mergePasses,
        long bytesRead,
        long bytesWritten,
        long ioReads,
        long ioWrites,
        long tempPeakBytes,
        long elapsedNanos) {

    public double seconds() {
        return elapsedNanos / 1_000_000_000.0;
    }

    public double inputMegabytes() {
        return records * (double) SortConfig.RECORD_BYTES / (1L << 20);
    }

    /** Пропускная способность по полезным данным: мегабайты входа в секунду. */
    public double megabytesPerSecond() {
        double seconds = seconds();
        return seconds == 0 ? 0 : inputMegabytes() / seconds;
    }
}
