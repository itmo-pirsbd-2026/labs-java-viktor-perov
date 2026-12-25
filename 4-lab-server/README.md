# Лабораторная 4: асинхронный gRPC-сервер над Go-движком через Panama

Онлайн-сервис предсказания ресурсов PostgreSQL. Java 25 принимает
YAML-спецификацию по gRPC, ставит расчёт в ограниченную очередь и вызывает
Go-движок `init-capacity-planner` **in-process через Panama FFM** (JNI не
используется). Сервер — каркас курсовой: порты/адаптеры, sync и async API,
backpressure, таймауты, кэш, метрики и graceful shutdown.

Коротко: Java-тесты и `go test -race` зелёные; на Apple M5 Pro сервер держит
несколько тысяч analytic-запросов/с на loopback, нативный расчёт через Panama
занимает ~119 мкс. Подробности и обоснование — в `REPORT.md`.

## Архитектура

```
gRPC / Netty (CapacityPlanner)
        │
        ▼
  CapacityGrpcService ── CapacityPlannerGrpc, health, reflection
        │
        ▼
  PlanService ── ResultCache (SHA-256(spec) + fingerprint опций, TTL/LRU)
        │
        ▼
  TaskRegistry (PENDING/RUNNING/CANCELLING/SUCCEEDED/FAILED/CANCELLED)
        │
        ▼
  EngineExecutor ── ThreadPoolExecutor, bounded queue, AbortPolicy → RESOURCE_EXHAUSTED
        │            platform threads (не virtual: FFM downcall может пинить carrier)
        ▼
  CapacityEngine (порт)
        │
        ▼
  PanamaCapacityEngine ── Arena, MemoryLayout, MethodHandle
        │
        ▼
  libcapacity.dylib/.so ── cgo, buildmode=c-shared, recover от panic
        │
        ▼
  init-capacity-planner/pkg/capacity (analytic/full конвейер + LocalPolicy)
```

Ключевые решения:

- **gRPC вместо HTTP.** Контракт описан в `src/main/proto/capacity/v1/capacity.proto`,
  есть reflection для `grpcurl` и стандартный `grpc.health.v1.Health`.
- **Panama вместо JNI.** Нет генераторов glue-кода и ручного `JNIEnv`;
  структуры описываются `MemoryLayout`, память — `Arena`, освобождение
  детерминировано.
- **Native-вызовы только на platform-потоках.** Блокирующий FFM downcall может
  закрепить (pin) carrier-поток виртуального потока. Пул воркеров ограничен.
- **JSON-контракт на границе C ABI.** Go уже формирует отчёт; Java не парсит
  его, а копирует и отдаёт клиенту в `report_json`.
- **Явные коэффициенты модели.** В движке есть `AnalyzeWith`/`UpscaleWith`:
  конкурентные запросы с разными `model_params` не портят друг другу расчёт.
- **Backpressure вместо деградации.** Переполнение очереди → `RESOURCE_EXHAUSTED`,
  а не бесконечное накопление задач.

### Изменения в Go-движке

Сервер использует публичный фасад `init-capacity-planner/pkg/capacity`:

- `PlanYAML`/`PlanJSON` — конвейер без глобального состояния и без записи в
  stdout/файлы; `ModeFull` запускает реальный PostgreSQL-микротест;
- `AnalyzeWith`/`UpscaleWith`/`RunMicroTestWithParams` — варианты с явными
  `ModelParams`;
- JSON-теги доменных структур приведены к `snake_case` (`vcpu`, `ram_mb`, …);
- движок подключается как публичный Go-модуль
  `github.com/mgfallen/init-capacity-planner v0.1.1`; `native/go.mod` не содержит
  локального `replace`. Обновление версии — `make engine-update ENGINE_VERSION=vX.Y.Z`.
  Сборке и Docker нужен доступ к GitHub/Go proxy.

## Makefile и Docker Compose

```bash
make test          # native + JUnit-тесты
make run           # gRPC-сервер на :18080 (full mode разрешён)
make full          # реальный PostgreSQL в testcontainers + pgbench, gRPC smoke
make analytic      # быстрый gRPC analytic smoke без Docker
make bench         # нагрузка на уже запущенный сервер
make engine-update # обновить версию Go-модуля движка
make compose-full  # Docker Compose: Java/gRPC в контейнере + host Docker socket
make compose-devdb # + долгоживущий dev postgres (profile devdb)
make compose-down  # остановить Compose
```

- `PORT` по умолчанию `18080`; можно `make full PORT=8080`.
- `make full` и `make analytic` запускают in-process gRPC smoke: поднимают
  `GrpcServer`, ходят в него настоящим Netty-клиентом и печатают отчёт.
- `make run` оставляет сервер работать для `grpcurl` и `make bench`.
- `make full`/`make compose-full` требуют запущенный Docker. Для Colima
  Makefile выставляет `DOCKER_HOST` и
  `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`.
- `postgres` в profile `devdb` — долгоживущая БД для psql; алгоритм её не
  использует, его PostgreSQL эфемерный.

## Быстрый старт

Требования: Go 1.27+, JDK 25 (подойдёт JBR из GoLand), clang, macOS или Linux.
Для `mode=full` — запущенный Docker. Для сборки gRPC нужен доступ к Maven
Central (зависимости `grpc-java`, `protobuf`).

### Сборка и тесты

```bash
cd 4-lab-server
make test
```

### Запуск gRPC-сервера

В первом терминале:

```bash
make run
```

Сервер слушает `127.0.0.1:18080` (`grpc://`), `CAPACITY_ALLOW_FULL_MODE=true`.
Остановка — `Ctrl+C`.

```bash
make run PORT=18081
# без пересборки, через Gradle run:
CAPACITY_PORT=18080 CAPACITY_ALLOW_FULL_MODE=true ./scripts/run.sh
```

### grpcurl

Установка (если ещё нет):

```bash
brew install grpcurl
# или
go install github.com/fullstorydev/grpcurl/cmd/grpcurl@latest
```

Проверка reflection/health/version/metrics:

```bash
grpcurl -plaintext 127.0.0.1:18080 list
grpcurl -plaintext 127.0.0.1:18080 grpc.health.v1.Health/Check
grpcurl -plaintext -d '{}' 127.0.0.1:18080 capacity.v1.CapacityPlanner/Version
grpcurl -plaintext -d '{}' 127.0.0.1:18080 capacity.v1.CapacityPlanner/Metrics
```

Analytic sync-запрос (YAML передаётся строкой `yaml_spec`):

```bash
BODY=$(python3 -c 'import json,sys; print(json.dumps({"yamlSpec": open(sys.argv[1]).read(), "mode": "MODE_ANALYTIC", "dryRun": True}))' examples/capacity-spec.yaml)
grpcurl -plaintext -d "$BODY" 127.0.0.1:18080 capacity.v1.CapacityPlanner/Plan
```

Full-запрос асинхронный (микротест ~30 секунд):

```bash
BODY=$(python3 -c 'import json,sys; print(json.dumps({"yamlSpec": open(sys.argv[1]).read(), "mode": "MODE_FULL", "dryRun": False, "timeoutMs": 900000}))' examples/short_hl_spec.yaml)
SUBMIT=$(grpcurl -plaintext -d "$BODY" 127.0.0.1:18080 capacity.v1.CapacityPlanner/Submit)
echo "$SUBMIT"
TASK_ID=$(printf '%s' "$SUBMIT" | python3 -c 'import json,sys; print(json.load(sys.stdin)["taskId"])')

for i in $(seq 1 60); do
  STATUS=$(grpcurl -plaintext -d "{\"taskId\":\"$TASK_ID\"}" 127.0.0.1:18080 capacity.v1.CapacityPlanner/Get)
  STATE=$(printf '%s' "$STATUS" | python3 -c 'import json,sys; print(json.load(sys.stdin)["state"])')
  echo "state=$STATE"
  [ "$STATE" = "SUCCEEDED" ] && { printf '%s\n' "$STATUS"; break; }
  [ "$STATE" = "FAILED" ] && { printf '%s\n' "$STATUS" >&2; break; }
  sleep 2
done
```

Отмена:

```bash
grpcurl -plaintext -d "{\"taskId\":\"$TASK_ID\"}" \
  127.0.0.1:18080 capacity.v1.CapacityPlanner/Cancel
```

`examples/prod_candidate.yaml` — пример «на сейчас» (`horizon_months: 0`);
для горизонта 3 месяца используйте `examples/short_hl_spec.yaml` или
поправьте `planning` в своей спеке.

## gRPC API

`service capacity.v1.CapacityPlanner`:

| RPC | Назначение |
|---|---|
| `Plan` | sync-расчёт; ждёт результат с `timeout_ms` |
| `Submit` | постановка async-задачи |
| `Get` | статус/результат задачи |
| `Cancel` | кооперативная отмена |
| `Version` | версии сервиса/движка |
| `Metrics` | Prometheus text |

Основные поля `PlanRequest`: `yaml_spec`, `mode` (`MODE_ANALYTIC`/`MODE_FULL`),
`dry_run`, `timeout_ms`, `runs`, `episodes`, `micro_cpu`. Лимит `yaml_spec` —
1 МиБ. Ошибки маппятся в gRPC-статусы:

- `INVALID_ARGUMENT` — невалидная спека/параметры;
- `RESOURCE_EXHAUSTED` — очередь переполнена или спека больше лимита;
- `FAILED_PRECONDITION` — full-режим выключен/задача уже завершена;
- `DEADLINE_EXCEEDED` — sync-таймаут; `task_id` передаётся в metadata
  `task-id`, задача продолжает считаться;
- `NOT_FOUND`, `CANCELLED`, `UNAVAILABLE`, `INTERNAL`.

`report_json` — JSON-отчёт движка как есть; gRPC-слой его не парсит.

## C ABI

`native/capacity.go` собирается как `-buildmode=c-shared`.

```c
typedef struct {
    int32_t mode;        // 0 analytic, 1 full (Docker micro-test)
    int32_t dry_run;
    int32_t runs;
    int32_t episodes;
    int32_t micro_cpu;
    int32_t reserved0;
    double  timeout_sec;
} cap_options;           // 32 байта

typedef struct {
    int32_t code;        // 0 OK, 1 invalid input, 2 internal, 3 unsupported, 4 timeout
    int32_t reserved0;
    char*   json;        // отчёт на успехе, NULL на ошибке
    int64_t json_len;
    char*   message;     // причина ошибки, NULL на успехе
    int64_t message_len;
    int64_t elapsed_ms;
} cap_result;            // 48 байт

int32_t CapacityVersion(char* buf, int32_t cap);
int32_t CapacityPlan(const char* spec_yaml, const cap_options* opts, cap_result* out);
void    CapacityStringFree(char* p);
```

Смещения и размеры зафиксированы `_Static_assert` в C и проверяются тестом
`NativeLayoutsTest` в Java. Go ловит panic внутри `CapacityPlan` и возвращает
code=2 с текстом, не роняя JVM. Владелец `json`/`message` — нативная сторона;
Java копирует байты и вызывает `CapacityStringFree` в `finally`.

## Конфигурация

| Переменная | По умолчанию | Смысл |
|---|---|---|
| `CAPACITY_BIND` | `127.0.0.1` | адрес bind |
| `CAPACITY_PORT` | `8080` | gRPC-порт (0 — случайный) |
| `CAPACITY_ENGINE_LIB` | `build/native/libcapacity.dylib` | путь к библиотеке |
| `CAPACITY_ENGINE_WORKERS` | `min(8, max(2, cores/2))` | размер пула движка |
| `CAPACITY_ENGINE_QUEUE` | `256` | размер очереди; 0 — без backlog |
| `CAPACITY_ENGINE_TIMEOUT_MS` | `2000` | sync-ожидание по умолчанию |
| `CAPACITY_MAX_SYNC_TIMEOUT_MS` | `120000` | верхняя граница `timeout_ms` |
| `CAPACITY_MAX_BODY_BYTES` | `1048576` | лимит `yaml_spec` |
| `CAPACITY_TASK_TTL_MS` | `600000` | TTL завершённых задач |
| `CAPACITY_CACHE_TTL_MS` | `300000` | TTL кэша результатов |
| `CAPACITY_CACHE_MAX_ENTRIES` | `1024` | LRU-размер кэша |
| `CAPACITY_SHUTDOWN_GRACE_MS` | `10000` | graceful shutdown |
| `CAPACITY_ALLOW_FULL_MODE` | `false` | разрешить `MODE_FULL` |

## Метрики

`capacity_grpc_requests_total{method,status}`,
`capacity_grpc_request_duration_seconds_{sum,count}`,
`capacity_engine_calls_total{result=ok|invalid|error|panic}`,
`capacity_engine_call_duration_seconds_{sum,count}`,
`capacity_engine_inflight`, `capacity_engine_queue_depth`,
`capacity_engine_workers`, `capacity_tasks_total{state}`,
`capacity_tasks_registered`, `capacity_cache_hits_total`,
`capacity_cache_misses_total`, `capacity_cache_entries`,
`capacity_build_info`.

Метрики отдаются RPC `CapacityPlanner/Metrics` в Prometheus-тексте.

## Тесты и замеры

```bash
make test            # Gradle + JUnit
./scripts/smoke.sh   # in-process gRPC analytic smoke
./scripts/load.sh 127.0.0.1:18080 examples/capacity-spec.yaml 2000 32
```

Покрыто: раскладка ABI, Panama binding, конкурентные вызовы, метрики,
LRU/TTL кэша, переполнение пула, отмена PENDING/RUNNING, sync/async gRPC,
gRPC-статусы, health/reflection.

Нагрузка (Apple M5 Pro, loopback, analytic dry-run, уникальный YAML-комментарий
на запрос — кэш не срабатывает): замеры выполняются `make bench` на запущенном
сервере. Стоимость самого расчёта: Go `BenchmarkPlanYAML` — 108 мкс/оп,
224 КБ, 1309 аллокаций; вызов через Panama — ~119 мкс/оп.

## Полный режим с PostgreSQL

`MODE_FULL` (`dry_run=false`) выполняет Блок 5 целиком: testcontainers
поднимает `postgres:16-alpine`, `pgbench` нагружает его ~30 секунд, телеметрия
(P95/mean, TPS, CPU/RAM) идёт в upscale и дальше в отчёт.

```bash
# Docker/Colima должен быть запущен
make full

# своя спека
make full SPEC=examples/prod_candidate.yaml
```

`MODE_FULL` требует `CAPACITY_ALLOW_FULL_MODE=true`; `make run`/`make full`
выставляют его. `dry_run=true` в full-режиме подставляет синтетическую
телеметрию (полезно проверить маршрут без Docker). Сбор RL-датасета
(`episodes>0`) в серверном фасаде пока не поддерживается.

## Ограничения и future work

- Отмена кооперативная: запущенный нативный вызов нельзя безопасно прервать
  средствами FFM. `Cancel` снимает задачу из очереди, а выполняющуюся помечает
  `CANCELLING`; её результат не публикуется.
- `MODE_FULL` требует работающего Docker и образа `postgres:16-alpine`.
- Задачи и кэш хранятся в памяти процесса; для нескольких инстансов нужен
  внешний store или sticky sessions.
- Нет TLS/аутентификации — каркас лабораторной, не production.
- Поддерживаются macOS/Linux; Windows ABI не проверялся.
- В планах: upcall-прогресс и стриминг, отмена через Go-context, HTTP adapter,
  single-flight дедупликация, OpenTelemetry.

## Структура

```
4-lab-server/
  native/                         cgo-обёртка + go.mod с зависимостью на GitHub-модуль
  src/main/proto/capacity/v1/     gRPC-контракт
  examples/                       capacity-spec.yaml, short_hl_spec.yaml, prod_candidate.yaml
  src/main/java/org/lab/capacity/ Main, config, app, engine, obs, server, tools
  src/test/java/                  JUnit-тесты, gRPC integration/overload
  scripts/                        build/test/run/smoke/full-smoke/load/build-native
  Dockerfile                      multi-stage: Go c-shared → Gradle installDist → JRE
  docker-compose.yml              gRPC-сервис + dev postgres (profile devdb)
  Makefile                        help/test/run/full/analytic/go/bench/compose
  build.gradle.kts, settings.gradle.kts
```

### Замечание о конвенциях

Проект — учебная лабораторная, а не Ozon-сервис. gRPC здесь выбран как
основной транспорт: health и reflection дают наблюдаемость без HTTP-debug
порта 84. Остальные разумные конвенции соблюдены: единый error-envelope
`code`+`message` в статусах задач, лимиты входа, таймауты, отсутствие секретов
в коде, stateless-обработчики (состояние задач — явный in-memory registry,
вынесенный из gRPC-слоя).
