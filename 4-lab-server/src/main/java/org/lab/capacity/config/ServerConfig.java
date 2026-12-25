package org.lab.capacity.config;

import java.nio.file.Path;

/**
 * Конфигурация сервера из переменных окружения. Все значения имеют безопасные
 * дефолты; некорректное значение приводит к падению на старте (exit code 2),
 * а не к неожиданному поведению под нагрузкой.
 */
public record ServerConfig(
        String bindHost,
        int port,
        Path engineLib,
        int engineWorkers,
        int engineQueue,
        long engineTimeoutMs,
        long maxSyncTimeoutMs,
        long maxBodyBytes,
        long taskTtlMs,
        long cacheTtlMs,
        int cacheMaxEntries,
        long shutdownGraceMs,
        int backlog,
        boolean allowFullMode) {

    public ServerConfig {
        if (bindHost == null || bindHost.isBlank()) {
            throw new IllegalArgumentException("bindHost is empty");
        }
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("port out of range: " + port);
        }
        if (engineWorkers <= 0) {
            throw new IllegalArgumentException("engineWorkers must be > 0");
        }
        if (engineQueue < 0) {
            throw new IllegalArgumentException("engineQueue must be >= 0");
        }
        if (engineTimeoutMs <= 0 || maxSyncTimeoutMs <= 0 || maxSyncTimeoutMs < engineTimeoutMs) {
            throw new IllegalArgumentException("invalid sync timeouts");
        }
        if (maxBodyBytes <= 0 || maxBodyBytes > 64L * 1024 * 1024) {
            throw new IllegalArgumentException("maxBodyBytes must be in (0, 64 MiB]");
        }
        if (taskTtlMs <= 0 || cacheTtlMs <= 0 || cacheMaxEntries <= 0 || shutdownGraceMs < 0) {
            throw new IllegalArgumentException("invalid TTL/cache/grace configuration");
        }
        if (backlog <= 0) {
            throw new IllegalArgumentException("backlog must be > 0");
        }
    }

    public static ServerConfig fromEnv() {
        int cores = Runtime.getRuntime().availableProcessors();
        int defaultWorkers = Math.min(8, Math.max(2, cores / 2));
        return new ServerConfig(
                env("CAPACITY_BIND", "127.0.0.1"),
                (int) envLong("CAPACITY_PORT", 8080L),
                Path.of(env("CAPACITY_ENGINE_LIB", "build/native/" + defaultLibraryName())),
                (int) envLong("CAPACITY_ENGINE_WORKERS", defaultWorkers),
                (int) envLong("CAPACITY_ENGINE_QUEUE", 256L),
                envLong("CAPACITY_ENGINE_TIMEOUT_MS", 2_000L),
                envLong("CAPACITY_MAX_SYNC_TIMEOUT_MS", 120_000L),
                envLong("CAPACITY_MAX_BODY_BYTES", 1_048_576L),
                envLong("CAPACITY_TASK_TTL_MS", 600_000L),
                envLong("CAPACITY_CACHE_TTL_MS", 300_000L),
                (int) envLong("CAPACITY_CACHE_MAX_ENTRIES", 1_024L),
                envLong("CAPACITY_SHUTDOWN_GRACE_MS", 10_000L),
                (int) envLong("CAPACITY_BACKLOG", 256L),
                envBool("CAPACITY_ALLOW_FULL_MODE", false));
    }

    private static String defaultLibraryName() {
        return System.getProperty("os.name").toLowerCase().contains("mac")
                ? "libcapacity.dylib"
                : "libcapacity.so";
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private static long envLong(String name, long defaultValue) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid " + name + ": " + value, e);
        }
    }

    private static boolean envBool(String name, boolean defaultValue) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return switch (value.trim().toLowerCase()) {
            case "1", "true", "yes", "on" -> true;
            case "0", "false", "no", "off" -> false;
            default -> throw new IllegalArgumentException("invalid " + name + ": " + value);
        };
    }
}
