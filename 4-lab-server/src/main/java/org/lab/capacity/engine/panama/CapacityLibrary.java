package org.lab.capacity.engine.panama;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;

/**
 * Низкоуровневый Panama-биндинг библиотеки {@code libcapacity}.
 *
 * <p>Класс не управляет потоками: он лишь выполняет downcall'ы и копирует
 * результат в heap. Вызывать его разрешено с platform-потоков (см.
 * {@code PanamaCapacityEngine}).
 */
public final class CapacityLibrary {

    private static final System.Logger LOG = System.getLogger(CapacityLibrary.class.getName());

    private final MethodHandle versionHandle;
    private final MethodHandle planHandle;
    private final MethodHandle freeHandle;
    private final String version;

    private CapacityLibrary(SymbolLookup lookup) {
        Linker linker = Linker.nativeLinker();
        this.versionHandle = linker.downcallHandle(
                find(lookup, "CapacityVersion"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        this.planHandle = linker.downcallHandle(
                find(lookup, "CapacityPlan"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        this.freeHandle = linker.downcallHandle(
                find(lookup, "CapacityStringFree"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        this.version = readVersion();
    }

    /**
     * Загружает библиотеку по абсолютному пути. Библиотека остаётся загруженной
     * до завершения процесса ({@link Arena#global()}).
     */
    public static CapacityLibrary load(Path libraryPath) {
        Objects.requireNonNull(libraryPath, "libraryPath");
        Path absolute = libraryPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) {
            throw new IllegalArgumentException("native library not found: " + absolute);
        }
        if (!CapacityLibrary.class.getModule().isNativeAccessEnabled()) {
            LOG.log(System.Logger.Level.WARNING,
                    "native access is not enabled; run with --enable-native-access=ALL-UNNAMED");
        }
        SymbolLookup lookup = SymbolLookup.libraryLookup(absolute, Arena.global());
        return new CapacityLibrary(lookup);
    }

    /** Версия движка, полученная из нативной библиотеки. */
    public String version() {
        return version;
    }

    /**
     * Выполняет расчёт. Возвращает копию JSON-отчёта; вся нативная память
     * освобождается до возврата.
     */
    public PlanOutcome plan(byte[] specYaml, PlanOptions options) throws EngineException {
        if (specYaml == null || specYaml.length == 0) {
            throw new EngineException(EngineException.CODE_INVALID_INPUT, "empty specification");
        }
        Objects.requireNonNull(options, "options");

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment spec = arena.allocate(specYaml.length + 1L);
            MemorySegment.copy(specYaml, 0, spec, ValueLayout.JAVA_BYTE, 0, specYaml.length);
            spec.set(ValueLayout.JAVA_BYTE, specYaml.length, (byte) 0);

            MemorySegment opts = arena.allocate(NativeLayouts.OPTIONS);
            opts.set(ValueLayout.JAVA_INT, NativeLayouts.OPTIONS_MODE, options.mode());
            opts.set(ValueLayout.JAVA_INT, NativeLayouts.OPTIONS_DRY_RUN, options.dryRun() ? 1 : 0);
            opts.set(ValueLayout.JAVA_INT, NativeLayouts.OPTIONS_RUNS, options.runs());
            opts.set(ValueLayout.JAVA_INT, NativeLayouts.OPTIONS_EPISODES, options.episodes());
            opts.set(ValueLayout.JAVA_INT, NativeLayouts.OPTIONS_MICRO_CPU, options.microCpu());
            opts.set(ValueLayout.JAVA_INT, NativeLayouts.OPTIONS_RESERVED, 0);
            opts.set(ValueLayout.JAVA_DOUBLE, NativeLayouts.OPTIONS_TIMEOUT, options.timeoutSec());

            MemorySegment result = arena.allocate(NativeLayouts.RESULT);
            result.fill((byte) 0);

            int code;
            try {
                code = (int) planHandle.invokeExact(spec, opts, result);
            } catch (Throwable t) {
                throw new EngineException(EngineException.CODE_INTERNAL,
                        "native CapacityPlan call failed: " + t);
            }

            MemorySegment jsonPtr = result.get(ValueLayout.ADDRESS, NativeLayouts.RESULT_JSON);
            long jsonLen = result.get(ValueLayout.JAVA_LONG, NativeLayouts.RESULT_JSON_LEN);
            MemorySegment messagePtr = result.get(ValueLayout.ADDRESS, NativeLayouts.RESULT_MESSAGE);
            long messageLen = result.get(ValueLayout.JAVA_LONG, NativeLayouts.RESULT_MESSAGE_LEN);
            long elapsedMs = result.get(ValueLayout.JAVA_LONG, NativeLayouts.RESULT_ELAPSED_MS);

            try {
                if (code != 0) {
                    String message = readString(messagePtr, messageLen);
                    if (message.isBlank()) {
                        message = "native engine error code " + code;
                    }
                    throw new EngineException(code, message);
                }
                String json = readString(jsonPtr, jsonLen);
                if (json.isEmpty()) {
                    throw new EngineException(EngineException.CODE_INTERNAL,
                            "native engine returned an empty report");
                }
                return new PlanOutcome(json, elapsedMs);
            } finally {
                free(jsonPtr);
                free(messagePtr);
            }
        }
    }

    private String readVersion() {
        try (Arena arena = Arena.ofConfined()) {
            int needed = (int) versionHandle.invokeExact(MemorySegment.NULL, 0);
            if (needed <= 0) {
                return "unknown";
            }
            int capacity = needed + 1;
            MemorySegment buffer = arena.allocate(capacity);
            int written = (int) versionHandle.invokeExact(buffer, capacity);
            if (written <= 0) {
                return "unknown";
            }
            return buffer.getString(0, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            throw new IllegalStateException("cannot read native engine version", t);
        }
    }

    private static MemorySegment find(SymbolLookup lookup, String name) {
        return lookup.find(name)
                .orElseThrow(() -> new IllegalStateException("native symbol not found: " + name));
    }

    private static String readString(MemorySegment pointer, long length) {
        if (pointer == null || pointer.address() == 0 || length <= 0) {
            return "";
        }
        MemorySegment segment = MemorySegment.ofAddress(pointer.address()).reinterpret(length);
        return new String(segment.toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_8);
    }

    private void free(MemorySegment pointer) {
        if (pointer == null || pointer.address() == 0) {
            return;
        }
        try {
            freeHandle.invokeExact(pointer);
        } catch (Throwable t) {
            LOG.log(System.Logger.Level.ERROR, "CapacityStringFree failed", t);
        }
    }
}
