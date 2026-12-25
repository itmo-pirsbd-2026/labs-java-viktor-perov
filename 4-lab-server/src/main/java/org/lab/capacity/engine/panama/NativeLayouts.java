package org.lab.capacity.engine.panama;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.StructLayout;
import java.lang.foreign.ValueLayout;

/**
 * Раскладка C-структур {@code cap_options} и {@code cap_result} в терминах
 * Panama MemoryLayout. Смещения и размеры продублированы в C через
 * {@code _Static_assert}; несовпадение обнаруживается при загрузке классов или
 * при первом вызове библиотеки.
 */
public final class NativeLayouts {

    private NativeLayouts() {
    }

    public static final StructLayout OPTIONS = MemoryLayout.structLayout(
            ValueLayout.JAVA_INT.withName("mode"),
            ValueLayout.JAVA_INT.withName("dry_run"),
            ValueLayout.JAVA_INT.withName("runs"),
            ValueLayout.JAVA_INT.withName("episodes"),
            ValueLayout.JAVA_INT.withName("micro_cpu"),
            ValueLayout.JAVA_INT.withName("reserved0"),
            ValueLayout.JAVA_DOUBLE.withName("timeout_sec"));

    public static final StructLayout RESULT = MemoryLayout.structLayout(
            ValueLayout.JAVA_INT.withName("code"),
            ValueLayout.JAVA_INT.withName("reserved0"),
            ValueLayout.ADDRESS.withName("json"),
            ValueLayout.JAVA_LONG.withName("json_len"),
            ValueLayout.ADDRESS.withName("message"),
            ValueLayout.JAVA_LONG.withName("message_len"),
            ValueLayout.JAVA_LONG.withName("elapsed_ms"));

    public static final long OPTIONS_MODE = offset(OPTIONS, "mode");
    public static final long OPTIONS_DRY_RUN = offset(OPTIONS, "dry_run");
    public static final long OPTIONS_RUNS = offset(OPTIONS, "runs");
    public static final long OPTIONS_EPISODES = offset(OPTIONS, "episodes");
    public static final long OPTIONS_MICRO_CPU = offset(OPTIONS, "micro_cpu");
    public static final long OPTIONS_RESERVED = offset(OPTIONS, "reserved0");
    public static final long OPTIONS_TIMEOUT = offset(OPTIONS, "timeout_sec");

    public static final long RESULT_CODE = offset(RESULT, "code");
    public static final long RESULT_JSON = offset(RESULT, "json");
    public static final long RESULT_JSON_LEN = offset(RESULT, "json_len");
    public static final long RESULT_MESSAGE = offset(RESULT, "message");
    public static final long RESULT_MESSAGE_LEN = offset(RESULT, "message_len");
    public static final long RESULT_ELAPSED_MS = offset(RESULT, "elapsed_ms");

    static {
        requireSize(OPTIONS, 32, "cap_options");
        requireSize(RESULT, 48, "cap_result");
        requireOffset(RESULT_JSON, 8, "cap_result.json");
        requireOffset(RESULT_JSON_LEN, 16, "cap_result.json_len");
        requireOffset(RESULT_MESSAGE, 24, "cap_result.message");
        requireOffset(RESULT_MESSAGE_LEN, 32, "cap_result.message_len");
        requireOffset(RESULT_ELAPSED_MS, 40, "cap_result.elapsed_ms");
    }

    private static long offset(StructLayout layout, String name) {
        return layout.byteOffset(MemoryLayout.PathElement.groupElement(name));
    }

    private static void requireSize(StructLayout layout, long expected, String name) {
        if (layout.byteSize() != expected) {
            throw new ExceptionInInitializerError(
                    name + " size is " + layout.byteSize() + ", expected " + expected);
        }
    }

    private static void requireOffset(long actual, long expected, String name) {
        if (actual != expected) {
            throw new ExceptionInInitializerError(
                    name + " offset is " + actual + ", expected " + expected);
        }
    }
}
