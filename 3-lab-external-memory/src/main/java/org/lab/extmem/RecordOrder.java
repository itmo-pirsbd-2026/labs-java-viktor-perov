package org.lab.extmem;

/** Единственное определение порядка записей: сначала ключ, затем значение. */
public final class RecordOrder {

    private RecordOrder() {
    }

    public static int compare(long keyA, long valueA, long keyB, long valueB) {
        int cmp = Long.compare(keyA, keyB);
        return cmp != 0 ? cmp : Long.compare(valueA, valueB);
    }
}
