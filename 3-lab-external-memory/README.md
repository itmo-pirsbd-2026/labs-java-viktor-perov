# Лабораторная 3: структура данных с внешней памятью

![CI](https://github.com/itmo-pirsbd-2026/labs-java-viktor-perov/actions/workflows/ci.yml/badge.svg?branch=3-lab-external-memory)

Внешняя сортировка слиянием и поисковый индекс по отсортированному файлу.
Данные лежат на диске, в памяти — только буфер генерации серий, буферы слияния
и разреженный верхний уровень индекса.

Две версии сортировки и три версии поиска на одном стенде:

- `NaiveExternalSorter` — учебное двухпутевое слияние на `DataInputStream`
  с буферами 8 КБ;
- `ExternalMergeSorter` — k-путевое слияние с буферами по 1 МБ и опциональным
  replacement selection;
- `NaiveFileIndex` — бинарный поиск прямо по файлу, `log2(N)` случайных чтений
  на запрос;
- `ExternalIndex` — разреженный индекс блоков (ISAM, статический B+-tree):
  одно чтение блока на запрос;
- `InMemoryIndex` — весь файл в памяти, верхняя граница для сравнения.

Коротко: широкий fan-in и большие буферы ускоряют сортировку в 1.9–2.3 раза
и вдвое сокращают I/O; индекс блоков ускоряет поиск в 17–21 раз против
бинарного по файлу. На 64 МБ это 343 мс и 0.68 мкс. Replacement selection
даёт меньше серий, но проигрывает по CPU — подробности в `REPORT.md`.

## Быстрые результаты

Медиана трёх прогонов после прогрева, page cache тёплый (на 1 ГБ naive —
один прогон, это дорого):

| Сортировка | 64 МБ | 256 МБ | 1 ГБ | I/O (64 МБ) |
|---|---:|---:|---:|---:|
| `naive` (2-путевая, 8 КБ) | 784 мс | 3 026 мс | 16 566 мс | 488 МБ |
| `k=2` (1 МБ) | 410 мс | 1 870 мс | 8 856 мс | 488 МБ |
| `k=64` (1 МБ) | **343 мс** | **1 585 мс** | **7 660 мс** | **244 МБ** |
| `selection`, равная память | 631 мс | 3 486 мс | 21 835 мс | 244 МБ |

Поиск по 200 тыс. запросов (половина промахов):

| Реализация | 64 МБ | 256 МБ | Чтений/запрос |
|---|---:|---:|---:|
| весь файл в памяти | 0.17 мкс | 0.26 мкс | 0 |
| бинарный по файлу | 14.0 мкс | 15.3 мкс | 22–24 |
| индекс, блок 4 КБ | **0.68 мкс** | **0.90 мкс** | **1** |
| индекс, блок 64 КБ | 3.6 мкс | 4.0 мкс | 1 |

JMH на 1 млн записей: 0.145 / 12.771 / 0.561 мкс на запрос для памяти,
файла и индекса с блоком 4 КБ соответственно. Все 21 тест проходит.

## Что смотреть

1. `REPORT.md` — алгоритмы внешней памяти, устройство обеих версий, итерации
   оптимизации, методика, результаты и ограничения.
2. `report/charts/` — SVG-графики: время и I/O сортировки, серии и проходы,
   replacement selection, латентность поиска и размер блока, а также
   флеймграфы CPU и I/O для сырой и оптимизированной версий.
3. Код: сначала `NaiveExternalSorter.java`, затем `ExternalMergeSorter.java`
   и `ExternalIndex.java`.
4. `report/raw/` — сырые результаты стендов, таблицы и JSON JMH.

## Где что лежит

| Путь                                                             | Что там                                                              |
|------------------------------------------------------------------|----------------------------------------------------------------------|
| `src/main/java/org/lab/extmem/ExternalSorter.java`               | общий API внешней сортировки                                         |
| `src/main/java/org/lab/extmem/SortConfig.java`                   | бюджет памяти, fan-in, размер буфера, стратегия серий               |
| `src/main/java/org/lab/extmem/SortStats.java`                    | что измерено: серии, проходы, байты, вызовы I/O, время              |
| `src/main/java/org/lab/extmem/NaiveExternalSorter.java`          | базовая двухпутевая сортировка на потоках                            |
| `src/main/java/org/lab/extmem/ExternalMergeSorter.java`         | k-путевое слияние и replacement selection                            |
| `src/main/java/org/lab/extmem/PairSorter.java`                   | quicksort по двум массивам `long` без объектов                      |
| `src/main/java/org/lab/extmem/RecordReader.java`                 | чтение записей через `FileChannel` и большой `ByteBuffer`            |
| `src/main/java/org/lab/extmem/RecordWriter.java`                 | буферизованная запись записей                                        |
| `src/main/java/org/lab/extmem/IoProfiler.java`                   | сэмплирующий I/O-профиль: стек на каждый 1 МБ чтения/записи          |
| `src/main/java/org/lab/extmem/ExternalIndex.java`                | разреженный индекс блоков, поиск и диапазонное чтение               |
| `src/main/java/org/lab/extmem/NaiveFileIndex.java`               | бинарный поиск по файлу                                              |
| `src/main/java/org/lab/extmem/InMemoryIndex.java`                | эталон: файл целиком в памяти                                        |
| `src/main/java/org/lab/extmem/bench/DataGen.java`                | генератор файлов: random, unique, sorted, reverse, duplicates        |
| `src/main/java/org/lab/extmem/bench/ExternalSortBench.java`      | стенд одной конфигурации сортировки                                  |
| `src/main/java/org/lab/extmem/bench/IndexBench.java`             | стенд поиска: латентность, обращения к файлу, проверка ответов       |
| `src/main/java/org/lab/extmem/bench/SearchBenchmark.java`        | JMH: поиск на 1 млн записей                                          |
| `src/main/java/org/lab/extmem/bench/SortBenchmark.java`          | JMH `SingleShotTime` — носитель для async-profiler                   |
| `src/main/java/org/lab/extmem/bench/FlameProbe.java`             | I/O-профиль одного прогона сортировки                                |
| `src/test/java/org/lab/extmem/ExternalSortTest.java`             | корректность обеих сортировок на разных бюджетах и стратегиях        |
| `src/test/java/org/lab/extmem/ExternalIndexTest.java`            | поиск, границы блоков, дубликаты, диапазоны, пустой файл            |
| `report/run_benchmarks.sh`                                       | полный прогон: данные, сортировки, индексы, JMH                      |
| `report/generate_charts.py`                                      | SVG из результатов стендов                                          |
| `report/summarize_results.py`                                    | markdown-таблицы из тех же данных                                    |
| `report/run_flamegraphs.sh`                                      | JMH+async-profiler для CPU, IoProfiler для I/O, сборка SVG           |
| `report/generate_flamegraphs.py`                                 | collapsed/folded-стеки → SVG и таблица горячих методов               |
| `report/raw/flame/`                                              | collapsed/folded-стеки и `summary.md`                                |
| `report/raw/sort-results.txt`                                    | сырые прогоны сортировки                                             |
| `report/raw/index-results.txt`                                   | сырые прогоны поиска                                                 |
| `report/raw/jmh-results.json`                                    | финальный прогон JMH                                                 |
| `report/raw/summary.md`                                          | сводные таблицы                                                      |

## Как запустить

Нужны JDK 21 и Gradle 8.x. Проверено на Eclipse Temurin 21.0.13.1 и Gradle
8.14.3. Обёртки `gradlew` в репозитории нет, команды запускаются системным
Gradle.

```bash
gradle test
gradle jmh
bash report/run_benchmarks.sh
python3 report/generate_charts.py
python3 report/summarize_results.py
ASPROF_LIB=/path/to/libasyncProfiler.dylib bash report/run_flamegraphs.sh
```

`run_flamegraphs.sh` требует async-profiler; остальные команды — нет. Скрипт
ищет библиотеку в `ASPROF_LIB`, затем в Homebrew и рядом с `asprof` в `PATH`.
Поставить можно, например, так:

```bash
brew install async-profiler
ASPROF_LIB="$(brew --prefix async-profiler)/lib/libasyncProfiler.dylib" \
  bash report/run_flamegraphs.sh
```

`run_benchmarks.sh` берёт jar из
`build/libs/3-lab-external-memory-1.0-SNAPSHOT.jar`, при отсутствии собирает
его. Данные пишутся в `report/raw/data/` (в git не попадают). Пути к логам
можно передать в скрипты через `--sort`, `--index`, `--jmh` и `--outdir`.

## CI

GitHub Actions запускает `.github/workflows/ci.yml` на push в
`3-lab-external-memory` и на PR в `main`: `gradle clean build` компилирует
проект и прогоняет 21 тест. При падении отчёт тестов сохраняется артефактом.

## Как читать код

`NaiveExternalSorter` повторяет учебную схему: читает кусок в два массива
`long`, сортирует и пишет серию через `DataOutputStream` с буфером 8 КБ,
затем сливает серии попарно, пока не останется одна. На каждом проходе
перечитывается и перезаписывается весь файл, поэтому проходов `log2(R)`.

`ExternalMergeSorter` делает то же самое, но читает и пишет через
`FileChannel` с мегабайтными буферами и сливает сразу `fanIn` серий через
min-heap курсоров. Число проходов падает до `log_fanIn(R)`, а число реальных
вызовов чтения и записи — на два-три порядка. Дополнительно доступен
replacement selection: min-heap размером в буфер выдаёт минимум, а записи
меньше последней выданной откладываются в следующую серию; на случайных
данных серия выходит примерно вдвое длиннее буфера.

`ExternalIndex` хранит на диске отсортированный файл, а в памяти — только
первый и последний ключ каждого блока плюс смещение. Поиск — бинарный по
разреженным ключам, затем один `read` блока и бинарный поиск внутри него.
`NaiveFileIndex` для сравнения делает `log2(N)` позиционных чтений по 16 байт.

CPU-флеймграф снимает `SortBenchmark`: JMH запускает одну сортировку в форке,
async-profiler собирает collapsed-стеки, `generate_flamegraphs.py` рисует SVG.
I/O-профиль снимает `FlameProbe` через `IoProfiler`: стек на каждый мегабайт,
ширина кадра — байты.

## Ограничения

Записи фиксированной ширины (16 байт), без сжатия и контрольных сумм.
Сортировка однопоточная, временные серии занимают до одного размера входа.
Page cache на машине прогревается прогонами, поэтому цифры отражают в первую
очередь стоимость буферов, вызовов и копирования, а не физических seek'ов;
на холодном диске выигрыш индекса блоков будет больше, чем здесь. CPU-флеймграф
не показывает ожидание диска: для объёма I/O есть отдельный флеймграф,
взвешенный по байтам.
