# Лабораторная 1: LSH-индекс

Две реализации LSH-индекса с одинаковым API и полный отчёт о замерах. Исходный
`LSHIndex` оставлен как эталон, оптимизированный `LSHIndexOptimized` ускоряет
поиск на 50 000 векторов с **854 нс до 6.94 нс (×123)** и убирает аллокации на
запрос с 8.4 КБ до нуля.

## С чего начать

1. **`REPORT.md`** — главный документ. В нём алгоритм, обе реализации, методика,
   проверка валидности бенчмарков, результаты JMH, нагрузочный тест, CPU/RAM/GC
   и ограничения.
2. **`report/charts/`** — графики из отчёта: ускорение, зависимость от `k` и `N`,
   пропускная способность, ресурсы под нагрузкой. Флеймграфы CPU и аллокаций
   лежат в `report/flamegraphs/`.
3. **Код** — сначала `LSHIndex.java`, потом `LSHIndexOptimized.java`. Разница
   между ними и есть суть работы.
4. **`report/raw/`** — сырые результаты и эксперименты. Нужны, если хотите
   проверить конкретную цифру, а не поверить таблице.

## Быстрые результаты

50 000 векторов, `k = 12`:

| Метрика | baseline | optimized |
|---|---:|---:|
| Поиск, 1 поток | 854 нс | 6.94 нс |
| Поиск, 4 потока | 1 085 нс | 7.88 нс |
| Построение индекса | 1.59 мс | 0.60 мс |
| Аллокации на запрос | 8.4 КБ | 0 |
| Пропускная способность, 1 поток | 1.2 млн/с | 143 млн/с |
| Пропускная способность, 8 потоков | 5.2 млн/с | 879 млн/с |

Нагрузка на 200 000 векторов, 8 потоков: **1.74 млн → 824 млн запросов/с**,
пик heap **1.25 ГБ → 32 МБ**, сборок мусора за 10 секунд **476 → 0**.

Все 36 тестов проходят. Подробности и оговорки — в `REPORT.md`.

## Где что лежит

| Путь | Что там |
|---|---|
| `REPORT.md` | полный отчёт: алгоритм, методика, результаты, ограничения |
| `build.gradle.kts` | сборка, зависимости JMH, параметры прогона |
| `src/main/java/org/lab/lsh/LSHIndex.java` | исходная реализация, не менялась |
| `src/main/java/org/lab/lsh/LSHIndexOptimized.java` | оптимизированная реализация |
| `src/main/java/org/lab/lsh/Vector3D.java` | вектор и скалярное произведение |
| `src/main/java/org/lab/lsh/bench/LshBenchmark.java` | сравнение версий по `k` и числу потоков |
| `src/main/java/org/lab/lsh/bench/GridBenchmark.java` | сетка `k × N` |
| `src/main/java/org/lab/lsh/bench/DatasetScalingBenchmark.java` | рост датасета при `k = 12` |
| `src/main/java/org/lab/lsh/bench/ThroughputBenchmark.java` | пропускная способность, 1 и 8 потоков |
| `src/main/java/org/lab/lsh/bench/LoadTest.java` | нагрузочный стенд: QPS, латентность, CPU, heap, GC |
| `src/main/java/org/lab/lsh/bench/BucketStats.java` | размеры бакетов на данных бенчмарка |
| `src/main/java/org/lab/lsh/bench/BenchParams.java` | общий список `k` для отчёта по бакетам |
| `src/test/java/LSHIndexTest.java` | тесты исходной реализации, 15 штук |
| `src/test/java/LSHIndexOptimizedTest.java` | эквивалентность baseline, особые `double`, конкурентность, 21 штука |
| `report/charts/` | SVG-графики отчёта |
| `report/flamegraphs/` | CPU- и alloc-флеймграфы, collapsed-стеки |
| `report/run_flamegraphs.sh` | сборка флеймграфов через async-profiler |
| `report/raw/results.json` | финальный прогон JMH |
| `report/raw/full-run.txt` | текстовый вывод того же прогона |
| `report/raw/load-tests.txt` | финальные нагрузочные сценарии |
| `report/raw/bucket-stats.txt` | распределение размеров бакетов |
| `report/raw/summary.md` | сводные таблицы, собранные скриптом |
| `report/raw/experiments/` | A/B-замеры, варианты хеша, прогоны до оптимизаций |
| `report/generate_charts.py` | собирает графики из JMH JSON и нагрузочных результатов |
| `report/summarize_results.py` | собирает markdown-таблицы из тех же данных |
| `report/run_load_tests.sh` | запускает все нагрузочные сценарии |

## Как читать код

`LSHIndex` хранит плоскости как `Vector3D[]`, бакеты в
`HashMap<Long, List<Vector3D>>`, а доступ защищает глобальный
`ReentrantReadWriteLock`. На каждый запрос он копирует весь бакет через
`List.copyOf`.

`LSHIndexOptimized` меняет горячий путь в шести местах: плоские `double[]`
вместо объектов, хеш сдвигом с одним `Long.reverse`, прямая таблица бакетов при
`k ≤ 16`, своя open-addressing таблица при `k > 16`, синхронизация на уровне
бакета и кеш неизменяемого снапшота. В `REPORT.md`, раздел «Две реализации»,
у каждого изменения есть объяснение и, где возможно, отдельный замер.

Тест `LSHIndexOptimizedTest.matchesBaselineBuckets` показывает, что обе версии
кладут векторы в одинаковые бакеты. Остальные тесты проверяют `±0.0`, `NaN`,
`±Infinity`, параллельную запись и чтение, а также отсутствие потерянных
вставок.

## Как запустить

Нужны JDK 21 и Gradle 8.x. Обёртки `gradlew` в репозитории нет, команды
запускаются системным Gradle. Проверено на Temurin 21.0.13.1 и Gradle 8.14.3.

```bash
gradle test                 # 36 тестов
gradle jmh                  # полный прогон JMH, около 11 минут
bash report/run_load_tests.sh
python3 report/generate_charts.py
python3 report/summarize_results.py
```

Флеймграфы требуют async-profiler и `flamegraph.pl` из FlameGraph:

```bash
ASYNC_PROFILER_LIB=/path/to/libasyncProfiler.dylib \
FLAMEGRAPH_PL=/path/to/flamegraph.pl \
bash report/run_flamegraphs.sh
```

Нагрузочный стенд и статистика бакетов запускаются из собранного jar:

```bash
java -Xms2g -Xmx2g -cp build/libs/1-lab-lsh-1.0-SNAPSHOT-jmh.jar \
     org.lab.lsh.bench.LoadTest impl=OPTIMIZED k=12 dataset=200000 \
     threads=1,4,8 duration=10 warmup=3

java -Xms2g -Xmx2g -cp build/libs/1-lab-lsh-1.0-SNAPSHOT-jmh.jar \
     org.lab.lsh.bench.BucketStats 50000
```

Параметры JMH (3 прогрева и 5 измерений по 1 секунде, один форк, GC-профайлер,
heap 2 ГБ) заданы в `build.gradle.kts`. Режим и единицы времени объявлены в
аннотациях бенчмарков.

## Что важно помнить

- Цифры получены на macOS 26.7.3, Apple M5 Pro, 15 ядер, 24 ГБ RAM, JDK 21.
  Абсолютные значения на другом железе будут другими, соотношение версий
  устойчиво.
- Основной бенчмарк поиска — read-only. Смешанная нагрузка с 5% записей
  измерена отдельно: оптимизированная версия остаётся в 4.7 раза быстрее по
  QPS, но p50 растёт с 9 нс до 3.5 мкс из-за инвалидации снапшотов.
- `findDuplicates` возвращает кандидатов из бакета, а не проверяет расстояние.
  Recall и precision в работе не измерялись.
