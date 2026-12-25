# Лабораторная 4: gRPC-сервер с заглушкой движка

Каркас онлайн-сервиса предсказания ресурсов PostgreSQL. Java 25 принимает
YAML-спецификацию по gRPC, ставит расчёт в ограниченную очередь, применяет
кэш, таймауты, отмену и метрики. Движок в этой ветке — **детерминированная
Java-заглушка**; реальная интеграция с Go через Panama FFM реализуется в
ветке `course-work`.

Коротко: gRPC-контракт, async API, bounded queue, backpressure, LRU/TTL-кэш,
health/reflection, Prometheus-метрики и graceful shutdown. CI проверяет
Java-тесты и gRPC smoke без Go, native-библиотеки и Docker.

## Архитектура

```
gRPC / Netty (CapacityPlanner)
        │
        ▼
  CapacityGrpcService ── health, reflection
        │
        ▼
  PlanService ── ResultCache (SHA-256(spec) + fingerprint опций, TTL/LRU)
        │
        ▼
  TaskRegistry (PENDING/RUNNING/CANCELLING/SUCCEEDED/FAILED/CANCELLED)
        │
        ▼
  EngineExecutor ── ThreadPoolExecutor, bounded queue, AbortPolicy → RESOURCE_EXHAUSTED
        │
        ▼
  CapacityEngine (порт)
        │
        ▼
  StubCapacityEngine ── детерминированный JSON без Go/Panama
```

Реальный движок (`native/capacity.go` + `libcapacity` + Panama) появится в
`course-work`; сервисный слой от этого не зависит.

## Запуск

Требования: JDK 25. Go и Docker не нужны.

```bash
cd 4-lab-server

make test            # JUnit-тесты
make run             # gRPC-сервер на 127.0.0.1:18080
make analytic        # in-process gRPC analytic smoke
make full            # in-process full smoke на stub (без Docker)
make bench           # нагрузка на уже запущенный сервер
```

`make run` работает в foreground; остановка — `Ctrl+C`.

Проверка через `grpcurl`:

```bash
grpcurl -plaintext 127.0.0.1:18080 list
grpcurl -plaintext 127.0.0.1:18080 grpc.health.v1.Health/Check
grpcurl -plaintext -d '{}' 127.0.0.1:18080 capacity.v1.CapacityPlanner/Version
grpcurl -plaintext -d '{}' 127.0.0.1:18080 capacity.v1.CapacityPlanner/Metrics
```

Analytic-запрос:

```bash
BODY=$(python3 -c 'import json,sys; print(json.dumps({"yamlSpec": open(sys.argv[1]).read(), "mode": "MODE_ANALYTIC", "dryRun": True}))' examples/capacity-spec.yaml)
grpcurl -plaintext -d "$BODY" 127.0.0.1:18080 capacity.v1.CapacityPlanner/Plan
```

Async full-запрос (в 4-lab обрабатывает stub, без PostgreSQL):

```bash
BODY=$(python3 -c 'import json,sys; print(json.dumps({"yamlSpec": open(sys.argv[1]).read(), "mode": "MODE_FULL", "dryRun": False, "timeoutMs": 900000}))' examples/short_hl_spec.yaml)
SUBMIT=$(grpcurl -plaintext -d "$BODY" 127.0.0.1:18080 capacity.v1.CapacityPlanner/Submit)
echo "$SUBMIT"
TASK_ID=$(printf '%s' "$SUBMIT" | python3 -c 'import json,sys; print(json.load(sys.stdin)["taskId"])')

grpcurl -plaintext -d "{\"taskId\":\"$TASK_ID\"}" \
  127.0.0.1:18080 capacity.v1.CapacityPlanner/Get
```

Отмена:

```bash
grpcurl -plaintext -d "{\"taskId\":\"$TASK_ID\"}" \
  127.0.0.1:18080 capacity.v1.CapacityPlanner/Cancel
```

## gRPC API

`service capacity.v1.CapacityPlanner`:

| RPC | Назначение |
|---|---|
| `Plan` | sync-расчёт с `timeout_ms` |
| `Submit` | постановка async-задачи |
| `Get` | статус/результат |
| `Cancel` | кооперативная отмена |
| `Version` | версии сервиса/движка |
| `Metrics` | Prometheus text |

`PlanRequest`: `yaml_spec`, `mode` (`MODE_ANALYTIC`/`MODE_FULL`), `dry_run`,
`timeout_ms`, `runs`, `episodes`, `micro_cpu`. Лимит `yaml_spec` — 1 МиБ.

Статусы: `INVALID_ARGUMENT`, `RESOURCE_EXHAUSTED`, `FAILED_PRECONDITION`,
`DEADLINE_EXCEEDED`, `NOT_FOUND`, `CANCELLED`, `UNAVAILABLE`, `INTERNAL`.
`report_json` — JSON-отчёт движка как есть; в 4-lab его формирует stub.

## Эксплуатационная часть

- `EngineExecutor`: platform-потоки, bounded queue, `AbortPolicy`.
- `PlanService`: кэш до очереди, TTL/LRU, fingerprint опций.
- `TaskRegistry`: PENDING/RUNNING/CANCELLING/SUCCEEDED/FAILED/CANCELLED.
- `Cancel`: PENDING отменяется сразу, RUNNING → CANCELLING.
- `GrpcServer`: Netty, `grpc.health.v1.Health`, reflection, graceful shutdown.

Конфигурация: `CAPACITY_BIND`, `CAPACITY_PORT`, `CAPACITY_ENGINE_WORKERS`,
`CAPACITY_ENGINE_QUEUE`, `CAPACITY_ENGINE_TIMEOUT_MS`,
`CAPACITY_MAX_SYNC_TIMEOUT_MS`, `CAPACITY_MAX_BODY_BYTES`,
`CAPACITY_TASK_TTL_MS`, `CAPACITY_CACHE_TTL_MS`,
`CAPACITY_CACHE_MAX_ENTRIES`, `CAPACITY_SHUTDOWN_GRACE_MS`,
`CAPACITY_ALLOW_FULL_MODE`.

Метрики отдаются RPC `CapacityPlanner/Metrics`:
`capacity_grpc_requests_total{method,status}`,
`capacity_grpc_request_duration_seconds_{sum,count}`,
`capacity_engine_calls_total{result}`, `capacity_tasks_total{state}`,
`capacity_engine_inflight`, `capacity_engine_queue_depth`,
`capacity_cache_hits_total`, `capacity_cache_misses_total`,
`capacity_cache_entries`, `capacity_build_info`.

## Docker

```bash
make compose-up       # Java/gRPC-сервис в Docker
make compose-devdb    # + долгоживущий dev postgres (profile devdb)
make compose-down
```

В 4-lab образ собирается без Go/native; реальная интеграция — в `course-work`.

## Структура

```
4-lab-server/
  src/main/proto/capacity/v1/     gRPC-контракт
  examples/                       capacity-spec, short_hl_spec, prod_candidate
  src/main/java/org/lab/capacity/ Main, app, config, engine/stub, obs, server, tools
  src/test/java/                  JUnit-тесты, gRPC integration/overload
  scripts/                        build/test/run/smoke/full-smoke/load
  Dockerfile                      Java/Gradle installDist → JRE
  docker-compose.yml              gRPC-сервис + dev postgres (profile devdb)
  Makefile                        help/test/run/full/analytic/bench/compose
  build.gradle.kts, settings.gradle.kts
```

## Что дальше: course-work

Ветка `course-work` создаётся от `4-lab` и добавляет:

- Go `c-shared` ABI;
- Panama FFM binding;
- зависимость `github.com/mgfallen/init-capacity-planner v0.1.0`;
- реальный analytic/full-конвейер и testcontainers;
- отдельный CI с Go/native/Docker.

В 4-lab эти части намеренно заменены на `StubCapacityEngine`.
