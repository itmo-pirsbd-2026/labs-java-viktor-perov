package org.lab.capacity.support;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.lab.capacity.engine.CapacityEngine;
import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;

/** Управляемый движок для unit-тестов сервисного слоя. */
public final class FakeEngine implements CapacityEngine {

    private final AtomicInteger calls = new AtomicInteger();
    private volatile CountDownLatch started = new CountDownLatch(0);
    private volatile CountDownLatch release = new CountDownLatch(0);
    private volatile EngineException failure;
    private volatile long delayMs;

    public FakeEngine blockUntilReleased(CountDownLatch started, CountDownLatch release) {
        this.started = started;
        this.release = release;
        return this;
    }

    public FakeEngine failWith(EngineException failure) {
        this.failure = failure;
        return this;
    }

    public FakeEngine delay(long delayMs) {
        this.delayMs = delayMs;
        return this;
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public String version() {
        return "fake/1.0";
    }

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public PlanOutcome plan(byte[] specYaml, PlanOptions options) throws EngineException {
        calls.incrementAndGet();
        started.countDown();
        try {
            if (delayMs > 0) {
                Thread.sleep(delayMs);
            }
            release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (failure != null) {
            throw failure;
        }
        return new PlanOutcome("{\"ok\":true,\"size\":" + specYaml.length + "}", 1);
    }
}
