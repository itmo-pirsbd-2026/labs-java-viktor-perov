package org.lab.capacity.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;

class PlanTaskTest {

    @Test
    void successPublishesPayloadTogetherWithState() {
        PlanTask task = new PlanTask(new byte[]{1}, PlanOptions.analytic(), "key");
        assertTrue(task.markRunning());
        assertTrue(task.markSucceeded(new PlanOutcome("{\"ok\":true}", 7), null));

        assertEquals(TaskState.SUCCEEDED, task.state());
        assertEquals("{\"ok\":true}", task.resultJson());
        assertEquals(7, task.elapsedMs());
    }

    @Test
    void rejectionFromPendingMarksFailedWithCause() {
        PlanTask task = new PlanTask(new byte[]{1}, PlanOptions.analytic(), "key");
        OverloadException cause = new OverloadException("queue is full", false);

        task.failWith(cause);

        assertEquals(TaskState.FAILED, task.state());
        assertSame(cause, task.failure());
    }
}
