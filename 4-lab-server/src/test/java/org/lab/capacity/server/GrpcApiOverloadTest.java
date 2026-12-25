package org.lab.capacity.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lab.capacity.app.EngineExecutor;
import org.lab.capacity.app.PlanService;
import org.lab.capacity.app.ResultCache;
import org.lab.capacity.app.TaskRegistry;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.grpc.CancelRequest;
import org.lab.capacity.grpc.CapacityPlannerGrpc;
import org.lab.capacity.grpc.GetRequest;
import org.lab.capacity.grpc.PlanMode;
import org.lab.capacity.grpc.PlanRequest;
import org.lab.capacity.grpc.SubmitResponse;
import org.lab.capacity.grpc.TaskStatus;
import org.lab.capacity.obs.Metrics;
import org.lab.capacity.support.FakeEngine;

class GrpcApiOverloadTest {

    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private GrpcServer grpc;
    private PlanService service;
    private ManagedChannel channel;
    private CapacityPlannerGrpc.CapacityPlannerBlockingStub stub;

    @AfterEach
    void tearDown() throws Exception {
        release.countDown();
        if (channel != null) {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
        if (grpc != null) {
            grpc.stop(100);
        }
        if (service != null) {
            service.shutdown(100);
        }
    }

    @Test
    void queueFullReturnsResourceExhaustedAndRunningTaskCanBeCancelled() throws Exception {
        FakeEngine engine = new FakeEngine().blockUntilReleased(started, release);
        Metrics metrics = new Metrics();
        ServerConfig config = new ServerConfig(
                "127.0.0.1", 0, Path.of("unused"), 1, 0,
                5_000, 20_000, 1_048_576, 60_000, 60_000, 32, 1_000, 16, false);
        service = new PlanService(engine,
                new EngineExecutor(config.engineWorkers(), config.engineQueue()),
                new TaskRegistry(config.taskTtlMs(), 100),
                new ResultCache(config.cacheTtlMs(), 8, metrics),
                metrics, config);
        grpc = new GrpcServer(config, service, metrics, new AtomicBoolean(true));
        grpc.start();
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpc.port()).usePlaintext().build();
        stub = CapacityPlannerGrpc.newBlockingStub(channel);

        SubmitResponse first = stub.submit(PlanRequest.newBuilder()
                .setYamlSpec("first")
                .setMode(PlanMode.MODE_ANALYTIC)
                .build());
        assertTrue(started.await(2, TimeUnit.SECONDS));

        StatusRuntimeException overload = org.junit.jupiter.api.Assertions.assertThrows(
                StatusRuntimeException.class,
                () -> stub.submit(PlanRequest.newBuilder()
                        .setYamlSpec("second")
                        .setMode(PlanMode.MODE_ANALYTIC)
                        .build()));
        assertEquals(Status.Code.RESOURCE_EXHAUSTED, Status.fromThrowable(overload).getCode());

        assertTrue(stub.cancel(CancelRequest.newBuilder()
                .setTaskId(first.getTaskId()).build()).getState().contains("CANCELLING"));

        release.countDown();
        TaskStatus status = null;
        for (int i = 0; i < 100; i++) {
            status = stub.get(GetRequest.newBuilder().setTaskId(first.getTaskId()).build());
            if ("CANCELLED".equals(status.getState())) {
                break;
            }
            Thread.sleep(20);
        }
        assertEquals("CANCELLED", status.getState());
    }
}
