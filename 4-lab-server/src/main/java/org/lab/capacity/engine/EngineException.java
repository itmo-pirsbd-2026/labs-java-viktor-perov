package org.lab.capacity.engine;

/**
 * Ошибка нативного движка. Код повторяет C ABI {@code cap_result.code}, чтобы
 * gRPC-слой мог выбрать статус ответа без разбора текста.
 */
public final class EngineException extends Exception {

    public static final int CODE_INVALID_INPUT = 1;
    public static final int CODE_INTERNAL = 2;
    public static final int CODE_UNSUPPORTED = 3;
    public static final int CODE_TIMEOUT = 4;

    private final int code;

    public EngineException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int code() {
        return code;
    }

    public boolean isInvalidInput() {
        return code == CODE_INVALID_INPUT;
    }
}
