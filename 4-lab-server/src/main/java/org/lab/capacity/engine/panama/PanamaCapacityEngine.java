package org.lab.capacity.engine.panama;

import java.nio.file.Path;
import java.util.Objects;

import org.lab.capacity.engine.CapacityEngine;
import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;

/**
 * Адаптер порта {@link CapacityEngine} над Panama-биндингом.
 *
 * <p>FFM downcall — блокирующая операция, которая может закрепить (pin)
 * carrier-поток виртуального потока. Поэтому адаптер явно запрещает вызов с
 * виртуального потока: сервис обязан использовать ограниченный пул
 * platform-потоков.
 */
public final class PanamaCapacityEngine implements CapacityEngine {

    private final CapacityLibrary library;

    public PanamaCapacityEngine(CapacityLibrary library) {
        this.library = Objects.requireNonNull(library, "library");
    }

    public static PanamaCapacityEngine load(Path libraryPath) {
        return new PanamaCapacityEngine(CapacityLibrary.load(libraryPath));
    }

    @Override
    public String version() {
        return library.version();
    }

    @Override
    public PlanOutcome plan(byte[] specYaml, PlanOptions options) throws EngineException {
        if (Thread.currentThread().isVirtual()) {
            throw new IllegalStateException(
                    "CapacityEngine.plan must run on a platform thread: a blocking FFM downcall may pin a virtual-thread carrier");
        }
        return library.plan(specYaml, options);
    }

    @Override
    public String name() {
        return "panama";
    }
}
