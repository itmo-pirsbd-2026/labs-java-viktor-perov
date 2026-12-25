package org.lab.capacity.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.obs.Metrics;
import org.lab.capacity.support.FakeEngine;

class PlanServiceTest {

    @Test
    void cacheHitSkipsEngine() throws Exception {
        try (Fixture fixture = new Fixture(1, 4)) {
            byte[] spec = "spec-a".getBytes(StandardCharsets.UTF_8);
            PlanService.Submission first = fixture.service.submit(spec, PlanOptions.analytic());
            first.future().get(1, TimeUnit.SECONDS);

            PlanService.Submission second = fixture.service.submit(spec, PlanOptions.analytic());
            assertTrue(second.cacheHit());
            assertEquals(TaskState.SUCCEEDED, second.task().state());
            assertEquals(1, fixture.engine.calls());
            assertNotNull(second.future().getNow(null));
        }
    }

    @Test
    void pendingTaskCanBeCancelled() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (Fixture fixture = new Fixture(1, 4)) {
            fixture.engine.blockUntilReleased(started, release);
            PlanService.Submission first = fixture.service.submit(
                    "first".getBytes(StandardCharsets.UTF_8), PlanOptions.analytic());
            assertTrue(started.await(2, TimeUnit.SECONDS));

            PlanService.Submission second = fixture.service.submit(
                    "second".getBytes(StandardCharsets.UTF_8), PlanOptions.analytic());
            PlanTask.CancelOutcome outcome = second.task().requestCancel();
            assertTrue(outcome.accepted());
            assertEquals(TaskState.CANCELLED, outcome.state());
            assertThrows(CancellationException.class,
                    () -> second.future().get(1, TimeUnit.SECONDS));

            release.countDown();
            first.future().get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void runningTaskCancellationDiscardsResult() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (Fixture fixture = new Fixture(1, 4)) {
            fixture.engine.blockUntilReleased(started, release);
            PlanService.Submission submission = fixture.service.submit(
                    "running".getBytes(StandardCharsets.UTF_8), PlanOptions.analytic());
            assertTrue(started.await(2, TimeUnit.SECONDS));

            PlanTask.CancelOutcome outcome = submission.task().requestCancel();
            assertTrue(outcome.accepted());
            assertEquals(TaskState.CANCELLING, outcome.state());

            release.countDown();
            assertThrows(CancellationException.class, () -> submission.future().get(2, TimeUnit.SECONDS));
            assertEquals(TaskState.CANCELLED, submission.task().state());
            assertNull(fixture.service.cache().get(submission.task().cacheKey()));
        }
    }

    @Test
    void engineFailureMarksTaskFailed() {
        try (Fixture fixture = new Fixture(1, 4)) {
            fixture.engine.failWith(new EngineException(EngineException.CODE_INVALID_INPUT, "bad spec"));
            PlanService.Submission submission = fixture.service.submit(
                    "bad".getBytes(StandardCharsets.UTF_8), PlanOptions.analytic());
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> submission.future().get(1, TimeUnit.SECONDS));
            assertInstanceOf(EngineException.class, failure.getCause());
            assertEquals(TaskState.FAILED, submission.task().state());
            assertNotNull(submission.task().error());
        }
    }

    @Test
    void overloadCompletesFutureExceptionally() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (Fixture fixture = new Fixture(1, 0)) {
            fixture.engine.blockUntilReleased(started, release);
            fixture.service.submit("first".getBytes(StandardCharsets.UTF_8), PlanOptions.analytic());
            assertTrue(started.await(2, TimeUnit.SECONDS));

            PlanService.Submission second = fixture.service.submit(
                    "second".getBytes(StandardCharsets.UTF_8), PlanOptions.analytic());
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> second.future().get(1, TimeUnit.SECONDS));
            assertInstanceOf(OverloadException.class, failure.getCause());

            release.countDown();
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final FakeEngine engine = new FakeEngine();
        private final Metrics metrics = new Metrics();
        private final PlanService service;

        private Fixture(int workers, int queue) {
            EngineExecutor executor = new EngineExecutor(workers, queue);
            TaskRegistry registry = new TaskRegistry(60_000, 100);
            ResultCache cache = new ResultCache(60_000, 16, metrics);
            ServerConfig config = new ServerConfig(
                    "127.0.0.1", 0, Path.of("unused"), workers, queue,
                    1_000, 5_000, 1_024, 60_000, 60_000, 16, 1_000, 16, false);
            this.service = new PlanService(engine, executor, registry, cache, metrics, config);
        }

        @Override
        public void close() {
            service.shutdown(0);
        }
    }
}
