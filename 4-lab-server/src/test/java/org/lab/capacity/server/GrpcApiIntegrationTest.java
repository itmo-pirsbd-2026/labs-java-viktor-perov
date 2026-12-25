package org.lab.capacity.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lab.capacity.app.EngineExecutor;
import org.lab.capacity.app.PlanService;
import org.lab.capacity.app.ResultCache;
import org.lab.capacity.app.TaskRegistry;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.engine.CapacityEngine;
import org.lab.capacity.engine.panama.PanamaCapacityEngine;
import org.lab.capacity.grpc.CancelRequest;
import org.lab.capacity.grpc.CapacityPlannerGrpc;
import org.lab.capacity.grpc.GetRequest;
import org.lab.capacity.grpc.MetricsRequest;
import org.lab.capacity.grpc.PlanMode;
import org.lab.capacity.grpc.PlanRequest;
import org.lab.capacity.grpc.PlanResponse;
import org.lab.capacity.grpc.SubmitResponse;
import org.lab.capacity.grpc.TaskStatus;
import org.lab.capacity.grpc.VersionRequest;
import org.lab.capacity.grpc.VersionResponse;
import org.lab.capacity.obs.Metrics;

class GrpcApiIntegrationTest {

    private CapacityEngine engine;
    private PlanService service;
    private GrpcServer grpc;
    private ManagedChannel channel;
    private CapacityPlannerGrpc.CapacityPlannerBlockingStub stub;
    private byte[] exampleSpec;

    @BeforeEach
    void setUp() throws Exception {
        Path library = Path.of(System.getProperty("capacity.library.path", "build/native/libcapacity.dylib"));
        Path specPath = Path.of(System.getProperty("capacity.example.spec",
                "examples/capacity-spec.yaml"));
        if (!Files.isRegularFile(specPath)) {
            throw new IllegalStateException("example spec not found: " + specPath.toAbsolutePath());
        }
        exampleSpec = Files.readAllBytes(specPath);
        engine = PanamaCapacityEngine.load(library);

        Metrics metrics = new Metrics();
        ServerConfig config = new ServerConfig(
                "127.0.0.1", 0, library, 2, 8,
                5_000, 20_000, 1_048_576, 60_000, 60_000, 64, 1_000, 16, false);
        EngineExecutor executor = new EngineExecutor(config.engineWorkers(), config.engineQueue());
        TaskRegistry registry = new TaskRegistry(config.taskTtlMs(), 1_000);
        ResultCache cache = new ResultCache(config.cacheTtlMs(), config.cacheMaxEntries(), metrics);
        service = new PlanService(engine, executor, registry, cache, metrics, config);
        grpc = new GrpcServer(config, service, metrics, new AtomicBoolean(true));
        grpc.start();
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpc.port()).usePlaintext().build();
        stub = CapacityPlannerGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (channel != null) {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
        if (grpc != null) {
            grpc.stop(100);
        }
        if (service != null) {
            service.shutdown(100);
        }
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    void versionMetricsAndSyncPlanWithCache() {
        VersionResponse version = stub.version(VersionRequest.getDefaultInstance());
        assertTrue(version.getEngineVersion().contains("capacity-native"), version.getEngineVersion());

        assertTrue(stub.metrics(MetricsRequest.getDefaultInstance()).getPrometheusText()
                .contains("capacity_grpc_requests_total"));

        PlanRequest request = PlanRequest.newBuilder()
                .setYamlSpec(new String(exampleSpec, StandardCharsets.UTF_8))
                .setMode(PlanMode.MODE_ANALYTIC)
                .setDryRun(true)
                .build();

        PlanResponse first = stub.plan(request);
        assertTrue(first.getReportJson().contains("\"final_vector\""), first.getReportJson());
        assertTrue(first.getReportJson().contains("\"input_hash\""), first.getReportJson());
        assertNotNull(first.getTaskId());

        PlanResponse second = stub.plan(request);
        assertTrue(second.getCacheHit());
    }

    @Test
    void asyncPlanCanBePolledAndCancelledOnlyWhileActive() throws Exception {
        String spec = new String(exampleSpec, StandardCharsets.UTF_8) + "\n# async variant\n";
        SubmitResponse submitted = stub.submit(PlanRequest.newBuilder()
                .setYamlSpec(spec)
                .setMode(PlanMode.MODE_ANALYTIC)
                .build());
        assertNotNull(submitted.getTaskId());

        TaskStatus status = null;
        for (int i = 0; i < 100; i++) {
            status = stub.get(GetRequest.newBuilder().setTaskId(submitted.getTaskId()).build());
            if ("SUCCEEDED".equals(status.getState()) || "FAILED".equals(status.getState())) {
                break;
            }
            Thread.sleep(20);
        }
        assertEquals("SUCCEEDED", status.getState(), status.getReportJson());
        assertTrue(status.getReportJson().contains("\"final_vector\""), status.getReportJson());

        StatusRuntimeException conflict = assertThrows(StatusRuntimeException.class,
                () -> stub.cancel(CancelRequest.newBuilder().setTaskId(submitted.getTaskId()).build()));
        assertEquals(Status.Code.FAILED_PRECONDITION, Status.fromThrowable(conflict).getCode());
    }

    @Test
    void invalidSpecAndOversizedSpecUseStatusCodes() {
        PlanRequest invalid = PlanRequest.newBuilder()
                .setYamlSpec("apiVersion: wrong\nkind: Wrong\n")
                .setMode(PlanMode.MODE_ANALYTIC)
                .build();
        StatusRuntimeException invalidError = assertThrows(StatusRuntimeException.class,
                () -> stub.plan(invalid));
        assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(invalidError).getCode());

        char[] oversized = new char[1_200_000];
        java.util.Arrays.fill(oversized, 'x');
        PlanRequest tooLarge = PlanRequest.newBuilder()
                .setYamlSpec(new String(oversized))
                .setMode(PlanMode.MODE_ANALYTIC)
                .build();
        StatusRuntimeException largeError = assertThrows(StatusRuntimeException.class,
                () -> stub.plan(tooLarge));
        assertEquals(Status.Code.RESOURCE_EXHAUSTED, Status.fromThrowable(largeError).getCode());
    }

    @Test
    void unknownTaskIsNotFound() {
        StatusRuntimeException notFound = assertThrows(StatusRuntimeException.class,
                () -> stub.get(GetRequest.newBuilder()
                        .setTaskId("00000000-0000-0000-0000-000000000001").build()));
        assertEquals(Status.Code.NOT_FOUND, Status.fromThrowable(notFound).getCode());
    }
}
