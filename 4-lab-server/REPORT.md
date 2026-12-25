# Лабораторная 4: gRPC-сервер с заглушкой движка

## Задача

Курсовая — онлайн-сервис предсказания ресурсов PostgreSQL. Нужен серверный
каркас: gRPC-контракт, sync и async API, ограничение параллельности,
таймауты, отмена, кэш, метрики и graceful shutdown.

В этой ветке движок намеренно заменён детерминированной Java-заглушкой
`StubCapacityEngine`. Это позволяет проверить серверный слой независимо от
Go, native-библиотеки и Docker. Реальная интеграция через Panama FFM живёт
в ветке `course-work`.

## Архитектура

```
gRPC / Netty
  → CapacityGrpcService
    → PlanService
      → ResultCache
      → TaskRegistry
      → EngineExecutor (bounded queue)
        → CapacityEngine (порт)
          → StubCapacityEngine
```

Сервисный слой не знает, какая реализация движка стоит за портом. В
`course-work` место заглушки занимает Panama-адаптер с Go c-shared.

## Почему gRPC

- контракт описан в `capacity.proto`, клиенты генерируются из него;
- reflection позволяет использовать `grpcurl` без копирования proto;
- стандартный `grpc.health.v1.Health` даёт liveness/readiness;
- ошибки маппятся в gRPC-статусы, а не в самодельные HTTP-коды;
- длинный full-расчёт естественно уходит в async `Submit` + `Get`.

## Очередь, состояния и отмена

Состояния: `PENDING → RUNNING → SUCCEEDED | FAILED`, плюс
`CANCELLING → CANCELLED`. Переходы — CAS над `AtomicReference`.

- `PENDING` отменяется сразу и не занимает воркер.
- `RUNNING` переводится в `CANCELLING`; результат не публикуется.
- Переполнение очереди (`AbortPolicy`) превращается в
  `RESOURCE_EXHAUSTED`; задача завершается `FAILED` с `QUEUE_FULL`.
- Sync `Plan` ждёт future с таймаутом. По таймауту клиент получает
  `DEADLINE_EXCEEDED` и `task-id` в metadata; задача продолжает считаться.

## Кэш

Ключ — `SHA-256(сырые байты спецификации) + fingerprint опций`
(`mode|dry_run|runs|episodes|micro_cpu`). Кэш — LRU с TTL, хранит только
успешные отчёты. Повторный запрос не занимает воркер и возвращает
`cache_hit=true`.

Ограничение: канонически эквивалентные YAML (другие комментарии/порядок
полей) дают разные ключи. Single-flight дедупликация оставлена как future
work.

## Заглушка движка

`StubCapacityEngine` возвращает детерминированный JSON:

- `input_hash` от SHA-256 входной спеки;
- `per_node_resources`/`final_vector`/`recommended`;
- `mode` и пометку, что это stub.

Этого достаточно для проверки gRPC-контракта, очереди, кэша, статусов и
smoke. Заглушка не имитирует реальную математику ёмкостного планирования.

## Наблюдаемость и эксплуатация

- метрики: `capacity_grpc_requests_total`,
  `capacity_grpc_request_duration_seconds`, `capacity_engine_calls_total`,
  `capacity_tasks_total`, `capacity_engine_inflight`,
  `capacity_engine_queue_depth`, `capacity_cache_*`, `capacity_build_info`;
- метрики отдаются RPC `CapacityPlanner/Metrics` в Prometheus-тексте;
- health — `grpc.health.v1.Health`;
- graceful shutdown: health → NOT_SERVING, остановка gRPC, затем executor.

## Тесты и CI

CI 4-lab не требует Go, native-сборки и Docker:

- `./gradlew test` — unit/integration тесты;
- `./gradlew smoke -Pmode=analytic` — in-process gRPC smoke на stub;
- Docker-образ собирается отдельным manual job.

Покрыто: gRPC Plan/Submit/Get/Cancel, коды ошибок, кэш, состояния задач,
переполнение пула, отмена, метрики и JSON-сборка отчёта.

## Ограничения

- Движок — заглушка; реального расчёта и full-микротеста в 4-lab нет.
- Отмена кооперативная: уже запущенный вызов не прерывается.
- Состояние задач и кэш — в памяти процесса.
- Нет TLS/аутентификации — каркас лабораторной.

## course-work

В `course-work` добавляются:

- Go c-shared ABI;
- Panama FFM binding;
- зависимость `github.com/mgfallen/init-capacity-planner v0.1.0`;
- реальный analytic/full-конвейер и testcontainers;
- CI с Go/native/Docker.

Контракт, очередь, кэш и gRPC-слой при этом не меняются.
