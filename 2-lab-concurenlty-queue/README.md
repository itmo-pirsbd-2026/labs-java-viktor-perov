# Лабораторная 2: конкурентная очередь

Три реализации одной очереди FIFO и бенчмарки только на JMH:

- `LockedQueue` держит `ArrayDeque` под одним `ReentrantLock`;
- `LinkedQueue` — неограниченная lock-free очередь Майкла — Скотта с ленивыми
  `head`/`tail` и захватом по полю узла;
- `RingQueue` — ограниченное lock-free кольцо Вьюкова без аллокаций на
  операцию.

Throughput считают JMH-группы `p1c1`, `p4c4`, `p8c8`. Латентность и p50/p99 —
JMH `SampleTime` с батчем 1024 пары. Аллокации и сборки — GC-профайлер JMH.
Самописных нагрузочных харнессов нет. JFR используется только для флеймграфов.

## Быстрые результаты

| Реализация | 1P1C | 4P4C | 8P8C | Аллокации, 4P4C |
|---|---:|---:|---:|---:|
| `LockedQueue` | 14.1 млн/с | **112.6 млн/с** | **102.2 млн/с** | 0.07 Б/оп |
| `LinkedQueue` | **394.0 млн/с** | 14.1 млн/с | 13.8 млн/с | 12.3 Б/оп |
| `RingQueue` | 368.5 млн/с | 16.1 млн/с | 14.3 млн/с | **0.09 Б/оп** |

В одном потоке пара `offer + poll` стоит 6.88 / 5.92 / 6.71 нс, p50 7 / 6 / 7
нс, p99 9 / 7 / 8 нс. Linked аллоцирует 24 байта на пару, остальные две
реализации почти ничего.

Lock-free выигрывает при 1P1C в 26–28 раз. При 4+4 и 8+8 лок выигрывает в 6–8
раз: его критическая секция короткая, а ждущие потоки паркуются. Подробности
и ограничения в `REPORT.md`.

## Что смотреть

1. `REPORT.md` — API, реализации, JMH-стенд, результаты, JFR-профилирование и
   ограничения.
2. `report/charts/` — throughput, scaling, latency, alloc.
3. `report/profiling/` — флеймграфы по JFR для 1P1C и 4P4C.
4. Код: сначала `LockedQueue.java`, затем `LinkedQueue.java` и `RingQueue.java`.
5. `report/raw/` — JSON и текстовый вывод JMH.

## Где что лежит

| Путь | Что там |
|---|---|
| `src/main/java/org/lab/queue/ConcurrentQueue.java` | общий API: `offer`, `poll`, `size` |
| `src/main/java/org/lab/queue/LockedQueue.java` | базовая реализация под одним локом |
| `src/main/java/org/lab/queue/LinkedQueue.java` | lock-free очередь Майкла — Скотта |
| `src/main/java/org/lab/queue/RingQueue.java` | ограниченное lock-free кольцо |
| `src/main/java/org/lab/queue/PaddedAtomics.java` | атомики с набивкой под cache line |
| `src/main/java/org/lab/queue/bench/QueueThroughputBenchmark.java` | JMH-группы 1P1C, 4P4C, 8P8C |
| `src/main/java/org/lab/queue/bench/QueueLatencyBenchmark.java` | JMH `SampleTime`: offer + poll |
| `src/main/java/org/lab/queue/bench/BenchSupport.java` | значения без аллокаций и предзаполнение |
| `src/main/java/org/lab/queue/bench/Impl.java` | список реализаций для JMH |
| `src/test/java/org/lab/queue/QueueContractTest.java` | FIFO, пустота, размер, `null`, ёмкость |
| `src/test/java/org/lab/queue/QueueConcurrencyTest.java` | потери, дубли, порядок, 1P/4C и 4P/4C |
| `report/raw/results.json` | полный прогон JMH |
| `report/raw/full-run.txt` | текстовый вывод JMH и stack-профайлера |
| `report/raw/summary.md` | сводные таблицы из JMH JSON |
| `report/charts/` | SVG-графики |
| `report/profiling/` | JFR-записи, флеймграфы, collapsed-стеки и top self |
| `report/run_profiles.sh` | JMH под JFR и сборка флеймграфов |
| `report/flamegraph.py` | JFR → SVG |
| `report/generate_charts.py` | JMH JSON → SVG |
| `report/summarize_results.py` | JMH JSON → markdown |

## Как читать код

`LockedQueue` — `ArrayDeque` под `ReentrantLock`. Все операции проходят через
один монитор. Просто, корректно, но при contention потоки выстраиваются в
очередь.

`LinkedQueue` устроена как очередь Майкла — Скотта. Вставка линкует узел CAS-ом
в `next` предыдущего хвоста. `tail` двигается лениво: только если поток пришёл
к хвосту не сразу, а шёл по списку. Извлечение забирает элемент CAS-ом по
`item` узла, а `head` двигается лениво, поэтому потребители не толкаются в одну
общую ссылку. Счётчика размера нет: `size()` обходит список, как в
`ConcurrentLinkedQueue`. Узлы не переиспользуются, поэтому ABA невозможна.

`RingQueue` — кольцо на `2^n` слотов. У каждого слота есть `sequence`. Вставка
CAS-ом занимает позицию на `tail`, пишет элемент и release-публикует номер
круга. Извлечение CAS-ом двигает `head`, читает элемент и release-освобождает
слот следующему кругу. Ёмкость фиксирована, при заполнении `offer` возвращает
`false`. Если потребитель уже сдвинул `head`, но ещё не освободил слот,
`offer` ждёт, а не возвращает `false`.

## Как запустить

Нужны JDK 21 и Gradle 8.x. Проверено на Eclipse Temurin 21.0.13.1 и Gradle
8.14.3.

```bash
gradle test
gradle jmh
bash report/run_profiles.sh
python3 report/generate_charts.py
python3 report/summarize_results.py
```

`gradle jmh` пишет JSON в `build/results/jmh/results.json`. Скрипты отчёта по
умолчанию читают `report/raw/results.json`; скопируйте файл туда или передайте
путь первым аргументом в `summarize_results.py` и через `--input` в
`generate_charts.py`.

`run_profiles.sh` пишет JFR-записи и собирает флеймграфы через
`report/flamegraph.py`. `jfr` входит в JDK 21.

## Ограничения

Цифры получены на macOS 26.7.3, Apple M5 Pro, 15 ядер, 24 ГБ RAM, JDK 21, G1.
На другом железе абсолютные значения будут другими.

JMH-группа зависит от prefill: в работе 65 536 элементов и ёмкость 2^21.
Другая занятость даст другие числа, особенно на 1P1C.

`SampleTime` измеряет батч 1024 пары, иначе таймер macOS грубее одной операции.
Перцентили относятся к паре `offer + poll`, а не к отдельному `offer`.

JMH не даёт процессорные ядра и пик heap. Для CPU-времени есть stack-профайлер
и JFR-флеймграфы, для памяти — аллокации и GC-профайлер.

`RingQueue` ограничена ёмкостью 2^21. `size()` у `LinkedQueue` обходит список
O(n), у кольца считается по счётчикам и может отставать.

Стенд не измеряет fairness, priority inversion и время блокировки. JFR-профили
сняты отдельно от основного JMH-прогона: профайлер добавляет overhead.
