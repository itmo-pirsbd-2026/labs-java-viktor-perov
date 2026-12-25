package org.lab.capacity.server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.HealthStatusManager;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import io.grpc.health.v1.HealthCheckResponse;

import org.lab.capacity.app.PlanService;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.obs.Metrics;

/**
 * gRPC-сервер с Netty-транспортом, стандартным health-сервисом и reflection
 * для grpcurl. Приложение остаётся транспорто-независимым: сервис работает
 * поверх {@link PlanService}.
 */
public final class GrpcServer implements AutoCloseable {

    public static final String SERVICE_NAME = "capacity-planner-server";
    public static final String SERVICE_VERSION = "1.0.0";

    private static final System.Logger LOG = System.getLogger(GrpcServer.class.getName());

    private final ServerConfig config;
    private final PlanService service;
    private final Metrics metrics;
    private final AtomicBoolean ready;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final HealthStatusManager health = new HealthStatusManager();

    private volatile Server server;

    public GrpcServer(ServerConfig config, PlanService service, Metrics metrics, AtomicBoolean ready) {
        this.config = config;
        this.service = service;
        this.metrics = metrics;
        this.ready = ready;
    }

    public void start() throws IOException {
        int maxMessage = (int) Math.min(Math.max(config.maxBodyBytes() + 1024, 4L * 1024 * 1024),
                64L * 1024 * 1024);
        Server created = NettyServerBuilder
                .forAddress(new InetSocketAddress(config.bindHost(), config.port()))
                .maxInboundMessageSize(maxMessage)
                .addService(new CapacityGrpcService(config, service, metrics))
                .addService(health.getHealthService())
                .addService(ProtoReflectionServiceV1.newInstance())
                .build()
                .start();
        this.server = created;
        health.setStatus("", HealthCheckResponse.ServingStatus.SERVING);
        LOG.log(System.Logger.Level.INFO, "listening on grpc://{0}:{1}",
                config.bindHost(), port());
    }

    public int port() {
        Server current = server;
        return current == null ? config.port() : current.getPort();
    }

    public void await() throws InterruptedException {
        stopped.await();
    }

    public void stop(long graceMs) {
        ready.set(false);
        health.enterTerminalState();
        Server current = server;
        if (current != null) {
            current.shutdown();
            try {
                if (!current.awaitTermination(Math.max(0, graceMs), TimeUnit.MILLISECONDS)) {
                    current.shutdownNow();
                }
            } catch (InterruptedException e) {
                current.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        stopped.countDown();
    }

    @Override
    public void close() {
        stop(0);
    }
}
