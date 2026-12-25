package org.lab.capacity;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.lab.capacity.app.EngineExecutor;
import org.lab.capacity.app.PlanService;
import org.lab.capacity.app.ResultCache;
import org.lab.capacity.app.TaskRegistry;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.engine.CapacityEngine;
import org.lab.capacity.engine.panama.PanamaCapacityEngine;
import org.lab.capacity.obs.Metrics;
import org.lab.capacity.server.GrpcServer;

/**
 * Точка сборки сервера: конфигурация → нативный движок → пул воркеров →
 * gRPC-адаптер → graceful shutdown.
 *
 * <p>Коды выхода: 2 — ошибка конфигурации, 3 — не загрузилась native-библиотека,
 * 1 — ошибка запуска gRPC-сервера.
 */
public final class Main {

    private static final System.Logger LOG = System.getLogger(Main.class.getName());
    private static final int MAX_REGISTERED_TASKS = 10_000;

    private Main() {
    }

    public static void main(String[] args) {
        ServerConfig config;
        try {
            config = ServerConfig.fromEnv();
        } catch (RuntimeException e) {
            System.err.println("configuration error: " + e.getMessage());
            System.exit(2);
            return;
        }

        Metrics metrics = new Metrics();

        CapacityEngine engine;
        try {
            engine = PanamaCapacityEngine.load(config.engineLib());
        } catch (Throwable t) {
            System.err.println("cannot load native engine library "
                    + config.engineLib().toAbsolutePath() + ": " + t);
            System.exit(3);
            return;
        }

        EngineExecutor executor = new EngineExecutor(config.engineWorkers(), config.engineQueue());
        TaskRegistry registry = new TaskRegistry(config.taskTtlMs(), MAX_REGISTERED_TASKS);
        ResultCache cache = new ResultCache(config.cacheTtlMs(), config.cacheMaxEntries(), metrics);
        PlanService service = new PlanService(engine, executor, registry, cache, metrics, config);

        metrics.gauge("capacity_engine_inflight", "Engine calls currently running", executor::activeCount);
        metrics.gauge("capacity_engine_queue_depth", "Engine queue depth", executor::queueSize);
        metrics.gauge("capacity_engine_workers", "Engine worker threads", executor::workers);
        metrics.gauge("capacity_cache_entries", "Result cache entries", cache::size);
        metrics.gauge("capacity_tasks_registered", "Tasks kept in the registry", registry::size);
        metrics.gauge("capacity_build_info", "Build info", () -> 1L);

        AtomicBoolean ready = new AtomicBoolean(true);
        GrpcServer grpc = new GrpcServer(config, service, metrics, ready);
        try {
            grpc.start();
        } catch (IOException e) {
            System.err.println("cannot start gRPC server: " + e.getMessage());
            service.shutdown(0);
            System.exit(1);
            return;
        }

        System.out.println("{\"ts\":\"" + java.time.Instant.now()
                + "\",\"level\":\"info\",\"message\":\"service started\","
                + "\"service\":\"" + GrpcServer.SERVICE_NAME + "\","
                + "\"version\":\"" + GrpcServer.SERVICE_VERSION + "\","
                + "\"port\":" + grpc.port() + ","
                + "\"engine\":\"" + service.engineVersion() + "\"}");

        AtomicBoolean shuttingDown = new AtomicBoolean();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (shuttingDown.compareAndSet(false, true)) {
                LOG.log(System.Logger.Level.INFO, "graceful shutdown requested");
                ready.set(false);
                grpc.stop(config.shutdownGraceMs());
                service.shutdown(config.shutdownGraceMs());
            }
        }, "capacity-shutdown"));

        try {
            grpc.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (shuttingDown.compareAndSet(false, true)) {
                ready.set(false);
                grpc.stop(config.shutdownGraceMs());
                service.shutdown(config.shutdownGraceMs());
            }
        }
    }
}
