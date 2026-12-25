package org.lab.capacity.tools;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import org.lab.capacity.app.EngineExecutor;
import org.lab.capacity.app.PlanService;
import org.lab.capacity.app.ResultCache;
import org.lab.capacity.app.TaskRegistry;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.engine.CapacityEngine;
import org.lab.capacity.engine.panama.PanamaCapacityEngine;
import org.lab.capacity.grpc.CapacityPlannerGrpc;
import org.lab.capacity.grpc.GetRequest;
import org.lab.capacity.grpc.MetricsRequest;
import org.lab.capacity.grpc.PlanMode;
import org.lab.capacity.grpc.PlanRequest;
import org.lab.capacity.grpc.PlanResponse;
import org.lab.capacity.grpc.SubmitResponse;
import org.lab.capacity.grpc.TaskStatus;
import org.lab.capacity.grpc.VersionRequest;
import org.lab.capacity.obs.Metrics;
import org.lab.capacity.server.GrpcServer;

/**
 * Автономный gRPC-smoke: поднимает сервер in-process, проверяет version/metrics
 * и выполняет analytic- или full-расчёт через настоящий Netty gRPC.
 *
 * <pre>
 * SmokeClient [spec.yaml] [analytic|full]
 * </pre>
 */
public final class SmokeClient {

    private SmokeClient() {
    }

    public static void main(String[] args) throws Exception {
        Path specPath = Path.of(args.length > 0 ? args[0] : "examples/short_hl_spec.yaml");
        String mode = args.length > 1 ? args[1].toLowerCase() : "analytic";
        if (!Files.isRegularFile(specPath)) {
            throw new IllegalArgumentException("spec not found: " + specPath.toAbsolutePath());
        }
        String spec = Files.readString(specPath, StandardCharsets.UTF_8);

        Path library = Path.of(System.getProperty("capacity.library.path", "build/native/libcapacity.dylib"));
        Metrics metrics = new Metrics();
        CapacityEngine engine = PanamaCapacityEngine.load(library);
        ServerConfig config = new ServerConfig(
                "127.0.0.1", 0, library, 2, 8,
                5_000, 900_000, 1_048_576, 600_000, 300_000, 1_024, 10_000, 16, true);
        EngineExecutor executor = new EngineExecutor(config.engineWorkers(), config.engineQueue());
        TaskRegistry registry = new TaskRegistry(config.taskTtlMs(), 1_000);
        ResultCache cache = new ResultCache(config.cacheTtlMs(), config.cacheMaxEntries(), metrics);
        PlanService service = new PlanService(engine, executor, registry, cache, metrics, config);
        GrpcServer server = new GrpcServer(config, service, metrics, new AtomicBoolean(true));
        ManagedChannel channel = null;
        try {
            server.start();
            channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.port()).usePlaintext().build();
            CapacityPlannerGrpc.CapacityPlannerBlockingStub stub = CapacityPlannerGrpc.newBlockingStub(channel);

            System.out.println("version=" + stub.version(VersionRequest.getDefaultInstance()).getVersion());
            System.out.println("engine=" + stub.version(VersionRequest.getDefaultInstance()).getEngineVersion());
            System.out.println("metrics_has_grpc=" + stub.metrics(MetricsRequest.getDefaultInstance())
                    .getPrometheusText().contains("capacity_grpc_requests_total"));

            PlanRequest request = PlanRequest.newBuilder()
                    .setYamlSpec(spec)
                    .setMode("full".equals(mode) ? PlanMode.MODE_FULL : PlanMode.MODE_ANALYTIC)
                    .setDryRun(!"full".equals(mode))
                    .setTimeoutMs(900_000)
                    .setMicroCpu(2)
                    .build();

            if ("full".equals(mode)) {
                SubmitResponse submitted = stub.submit(request);
                System.out.println("submit=" + submitted.getTaskId() + " state=" + submitted.getState());
                TaskStatus status = null;
                for (int i = 0; i < 300; i++) {
                    status = stub.get(GetRequest.newBuilder().setTaskId(submitted.getTaskId()).build());
                    System.out.println("state=" + status.getState());
                    if ("SUCCEEDED".equals(status.getState())
                            || "FAILED".equals(status.getState())
                            || "CANCELLED".equals(status.getState())) {
                        break;
                    }
                    Thread.sleep(2_000);
                }
                if (status == null || !"SUCCEEDED".equals(status.getState())) {
                    String error = status == null ? "no status" : status.getError().getMessage();
                    throw new IllegalStateException("full smoke failed: " + error);
                }
                System.out.println(status.getReportJson());
                System.out.println("FULL SMOKE OK");
            } else {
                PlanResponse response = stub.withDeadlineAfter(60, TimeUnit.SECONDS).plan(request);
                System.out.println(response.getReportJson());
                System.out.println("ANALYTIC SMOKE OK");
            }
        } finally {
            if (channel != null) {
                channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
            }
            server.stop(100);
            service.shutdown(100);
            engine.close();
        }
    }
}
