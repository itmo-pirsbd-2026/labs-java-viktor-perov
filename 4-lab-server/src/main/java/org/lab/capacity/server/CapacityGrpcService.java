package org.lab.capacity.server;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import org.lab.capacity.app.OverloadException;
import org.lab.capacity.app.PlanService;
import org.lab.capacity.app.PlanTask;
import org.lab.capacity.app.TaskState;
import org.lab.capacity.config.ServerConfig;
import org.lab.capacity.engine.EngineException;
import org.lab.capacity.engine.PlanOptions;
import org.lab.capacity.engine.PlanOutcome;
import org.lab.capacity.grpc.CancelRequest;
import org.lab.capacity.grpc.CancelResponse;
import org.lab.capacity.grpc.CapacityPlannerGrpc;
import org.lab.capacity.grpc.GetRequest;
import org.lab.capacity.grpc.MetricsRequest;
import org.lab.capacity.grpc.MetricsResponse;
import org.lab.capacity.grpc.PlanMode;
import org.lab.capacity.grpc.PlanRequest;
import org.lab.capacity.grpc.PlanResponse;
import org.lab.capacity.grpc.SubmitResponse;
import org.lab.capacity.grpc.TaskError;
import org.lab.capacity.grpc.TaskStatus;
import org.lab.capacity.grpc.VersionRequest;
import org.lab.capacity.grpc.VersionResponse;
import org.lab.capacity.obs.Metrics;

/**
 * gRPC-адаптер над {@link PlanService}. Транспорт не знает о Panama и пуле
 * platform-потоков: он только валидирует запрос, переводит его в
 * {@link PlanOptions} и отображает ошибки в gRPC-статусы.
 */
public final class CapacityGrpcService extends CapacityPlannerGrpc.CapacityPlannerImplBase {

    private static final Metadata.Key<String> TASK_ID =
            Metadata.Key.of("task-id", Metadata.ASCII_STRING_MARSHALLER);

    private final ServerConfig config;
    private final PlanService service;
    private final Metrics metrics;

    public CapacityGrpcService(ServerConfig config, PlanService service, Metrics metrics) {
        this.config = config;
        this.service = service;
        this.metrics = metrics;
    }

    @Override
    public void plan(PlanRequest request, StreamObserver<PlanResponse> observer) {
        handle("Plan", observer, () -> {
            PlanCall call = planCall(request, false);
            PlanService.Submission submission = call.submission();
            PlanTask task = submission.task();
            try {
                PlanOutcome outcome = submission.future().get(call.timeoutMs(), TimeUnit.MILLISECONDS);
                return PlanResponse.newBuilder()
                        .setTaskId(task.id().toString())
                        .setState(task.state().name())
                        .setCacheHit(submission.cacheHit())
                        .setElapsedMs(outcome.elapsedMs())
                        .setReportJson(outcome.json())
                        .build();
            } catch (TimeoutException e) {
                throw withTaskId(Status.DEADLINE_EXCEEDED.withDescription(
                        "plan did not finish within " + call.timeoutMs() + " ms"), task.id());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw Status.INTERNAL.withDescription("interrupted while waiting for the plan").asRuntimeException();
            } catch (ExecutionException e) {
                throw mapFailure(e.getCause() == null ? e : e.getCause(), task.id());
            } catch (CancellationException e) {
                throw withTaskId(Status.CANCELLED.withDescription("task was cancelled"), task.id());
            }
        });
    }

    @Override
    public void submit(PlanRequest request, StreamObserver<SubmitResponse> observer) {
        handle("Submit", observer, () -> {
            PlanCall call = planCall(request, true);
            PlanService.Submission submission = call.submission();
            PlanTask task = submission.task();
            Throwable earlyFailure = earlyFailure(submission);
            if (earlyFailure != null) {
                throw mapFailure(earlyFailure, task.id());
            }
            return SubmitResponse.newBuilder()
                    .setTaskId(task.id().toString())
                    .setState(task.state().name())
                    .setCacheHit(submission.cacheHit())
                    .build();
        });
    }

    @Override
    public void get(GetRequest request, StreamObserver<TaskStatus> observer) {
        handle("Get", observer, () -> {
            UUID id = parseTaskId(request.getTaskId());
            PlanTask task = service.task(id);
            if (task == null) {
                throw Status.NOT_FOUND.withDescription("task not found: " + id).asRuntimeException();
            }
            TaskStatus.Builder status = TaskStatus.newBuilder()
                    .setTaskId(task.id().toString())
                    .setState(task.state().name())
                    .setSubmittedAt(task.submittedAt().toString())
                    .setElapsedMs(task.elapsedMs());
            if (task.startedAt() != null) {
                status.setStartedAt(task.startedAt().toString());
            }
            if (task.finishedAt() != null) {
                status.setFinishedAt(task.finishedAt().toString());
            }
            if (task.state() == TaskState.SUCCEEDED && task.resultJson() != null) {
                status.setReportJson(task.resultJson());
            }
            Throwable failure = task.failure();
            if (task.state() == TaskState.CANCELLED) {
                status.setError(TaskError.newBuilder().setCode("CANCELLED").setMessage("task cancelled"));
            } else if (failure != null) {
                status.setError(TaskError.newBuilder()
                        .setCode(failureCode(failure))
                        .setMessage(failure.getMessage() == null ? failure.toString() : failure.getMessage()));
            }
            return status.build();
        });
    }

    @Override
    public void cancel(CancelRequest request, StreamObserver<CancelResponse> observer) {
        handle("Cancel", observer, () -> {
            UUID id = parseTaskId(request.getTaskId());
            PlanTask.CancelOutcome outcome = service.cancel(id);
            if (outcome == null) {
                throw Status.NOT_FOUND.withDescription("task not found: " + id).asRuntimeException();
            }
            if (!outcome.accepted()) {
                throw Status.FAILED_PRECONDITION.withDescription(
                        "task is already in state " + outcome.state()).asRuntimeException();
            }
            return CancelResponse.newBuilder()
                    .setTaskId(id.toString())
                    .setState(outcome.state().name())
                    .setAccepted(true)
                    .build();
        });
    }

    @Override
    public void version(VersionRequest request, StreamObserver<VersionResponse> observer) {
        handle("Version", observer, () -> VersionResponse.newBuilder()
                .setService(GrpcServer.SERVICE_NAME)
                .setVersion(GrpcServer.SERVICE_VERSION)
                .setEngine(service.engineName())
                .setEngineVersion(service.engineVersion())
                .setJavaVersion(System.getProperty("java.version"))
                .setOs(System.getProperty("os.name") + " " + System.getProperty("os.arch"))
                .build());
    }

    @Override
    public void metrics(MetricsRequest request, StreamObserver<MetricsResponse> observer) {
        handle("Metrics", observer, () -> MetricsResponse.newBuilder()
                .setPrometheusText(metrics.render())
                .build());
    }

    private PlanCall planCall(PlanRequest request, boolean async) {
        byte[] spec = specOf(request);
        int mode = modeOf(request);
        if (mode == PlanOptions.MODE_FULL && !config.allowFullMode()) {
            throw Status.FAILED_PRECONDITION.withDescription("full mode is disabled on this server")
                    .asRuntimeException();
        }
        long defaultWaitMs = mode == PlanOptions.MODE_FULL
                ? service.maxTimeoutMs()
                : service.defaultTimeoutMs();
        long requested = request.getTimeoutMs();
        long timeoutMs = requested <= 0 ? defaultWaitMs : Math.min(requested, service.maxTimeoutMs());
        double engineTimeoutSec = (async ? service.maxTimeoutMs() : timeoutMs) / 1000.0;
        PlanOptions options;
        try {
            options = new PlanOptions(
                    mode,
                    mode != PlanOptions.MODE_FULL || request.getDryRun(),
                    request.getRuns(),
                    request.getEpisodes(),
                    request.getMicroCpu() <= 0 ? 2 : request.getMicroCpu(),
                    engineTimeoutSec);
        } catch (IllegalArgumentException e) {
            throw Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException();
        }
        return new PlanCall(service.submit(spec, options), timeoutMs);
    }

    private byte[] specOf(PlanRequest request) {
        String yaml = request.getYamlSpec();
        if (yaml == null || yaml.isEmpty()) {
            throw Status.INVALID_ARGUMENT.withDescription("yaml_spec is empty").asRuntimeException();
        }
        byte[] bytes = yaml.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > config.maxBodyBytes()) {
            throw Status.RESOURCE_EXHAUSTED.withDescription(
                    "yaml_spec exceeds " + config.maxBodyBytes() + " bytes").asRuntimeException();
        }
        return bytes;
    }

    private static int modeOf(PlanRequest request) {
        return switch (request.getMode()) {
            case MODE_ANALYTIC -> PlanOptions.MODE_ANALYTIC;
            case MODE_FULL -> PlanOptions.MODE_FULL;
            default -> throw Status.INVALID_ARGUMENT
                    .withDescription("unknown mode: " + request.getModeValue()).asRuntimeException();
        };
    }

    private static UUID parseTaskId(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw Status.INVALID_ARGUMENT.withDescription("invalid task id: " + raw).asRuntimeException();
        }
    }

    private static Throwable earlyFailure(PlanService.Submission submission) {
        if (!submission.future().isCompletedExceptionally()) {
            return null;
        }
        try {
            submission.future().join();
            return null;
        } catch (CancellationException e) {
            return e;
        } catch (RuntimeException e) {
            return e.getCause() == null ? e : e.getCause();
        }
    }

    private static StatusRuntimeException mapFailure(Throwable failure, UUID taskId) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof OverloadException overload) {
                Status status = overload.shuttingDown() ? Status.UNAVAILABLE : Status.RESOURCE_EXHAUSTED;
                return withTaskId(status.withDescription(overload.getMessage()), taskId);
            }
            if (current instanceof EngineException engineFailure) {
                Status status = switch (engineFailure.code()) {
                    case EngineException.CODE_INVALID_INPUT -> Status.INVALID_ARGUMENT;
                    case EngineException.CODE_UNSUPPORTED -> Status.FAILED_PRECONDITION;
                    case EngineException.CODE_TIMEOUT -> Status.DEADLINE_EXCEEDED;
                    default -> Status.INTERNAL;
                };
                return withTaskId(status.withDescription(engineFailure.getMessage()), taskId);
            }
            if (current instanceof CancellationException) {
                return withTaskId(Status.CANCELLED.withDescription("task cancelled"), taskId);
            }
            current = current.getCause();
        }
        return withTaskId(Status.INTERNAL.withDescription(String.valueOf(failure)), taskId);
    }

    private static StatusRuntimeException withTaskId(Status status, UUID taskId) {
        Metadata metadata = new Metadata();
        if (taskId != null) {
            metadata.put(TASK_ID, taskId.toString());
        }
        return status.asRuntimeException(metadata);
    }

    private static String failureCode(Throwable failure) {
        if (failure instanceof EngineException engineFailure) {
            return switch (engineFailure.code()) {
                case EngineException.CODE_INVALID_INPUT -> "INVALID_SPEC";
                case EngineException.CODE_UNSUPPORTED -> "UNSUPPORTED_MODE";
                case EngineException.CODE_TIMEOUT -> "TIMEOUT";
                default -> "INTERNAL";
            };
        }
        if (failure instanceof OverloadException overload) {
            return overload.shuttingDown() ? "SHUTTING_DOWN" : "QUEUE_FULL";
        }
        return "INTERNAL";
    }

    private <T> void handle(String method, StreamObserver<T> observer, Call<T> call) {
        long started = System.nanoTime();
        String status = "OK";
        try {
            T response = call.invoke();
            observer.onNext(response);
            observer.onCompleted();
        } catch (StatusRuntimeException e) {
            status = e.getStatus().getCode().name();
            observer.onError(e);
        } catch (Throwable t) {
            status = "INTERNAL";
            observer.onError(Status.INTERNAL.withDescription(String.valueOf(t)).asRuntimeException());
        } finally {
            metrics.counter("capacity_grpc_requests_total", "gRPC requests",
                    "method", method, "status", status);
            metrics.duration("capacity_grpc_request_duration_seconds", "gRPC request duration",
                    System.nanoTime() - started, "method", method);
        }
    }

    private record PlanCall(PlanService.Submission submission, long timeoutMs) {
    }

    @FunctionalInterface
    private interface Call<T> {
        T invoke();
    }
}
