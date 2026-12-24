#!/usr/bin/env bash
# Полный прогон стендов: генерация данных, сортировка, поиск, JMH.
# Использование: report/run_benchmarks.sh
# Переменные: JAVA (по умолчанию java), GRADLE (по умолчанию gradle),
#             RUN_JMH=0 чтобы пропустить JMH.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
java_bin="${JAVA:-java}"
gradle_bin="${GRADLE:-gradle}"
jar="$root/build/libs/3-lab-external-memory-1.0-SNAPSHOT.jar"
data="$root/report/raw/data"
out="$root/report/raw/out"
sort_log="$root/report/raw/sort-results.txt"
index_log="$root/report/raw/index-results.txt"

mkdir -p "$data" "$out"
if [[ ! -f "$jar" ]]; then
  (cd "$root" && "$gradle_bin" jar)
fi

: > "$sort_log"
: > "$index_log"
{
  echo "### environment"
  date
  uname -a
  "$java_bin" -version 2>&1
  echo "jar: $jar"
  echo
} >> "$sort_log"

generate() {
  local file=$1 records=$2 pattern=$3
  if [[ ! -f "$data/$file" ]]; then
    "$java_bin" -cp "$jar" org.lab.extmem.bench.DataGen \
      --out="$data/$file" --records="$records" --pattern="$pattern"
  fi
}

sort_bench() {
  local impl=$1 input=$2 memory=$3 fanin=$4 strategy=$5 warmup=${6:-1} repeats=${7:-3}
  local name
  name="$(basename "$input" .bin)"
  echo "### sort impl=$impl input=$(basename "$input") memory=$memory fanin=$fanin strategy=$strategy" >> "$sort_log"
  "$java_bin" -Xms2g -Xmx2g -cp "$jar" org.lab.extmem.bench.ExternalSortBench \
    --input="$input" --output="$out/sorted-$name.bin" --impl="$impl" \
    --memory="$memory" --fanin="$fanin" --io=1m --strategy="$strategy" \
    --warmup="$warmup" --repeats="$repeats" \
    | grep -E '^(BENCH|RESULT|VERIFY)' | tee -a "$sort_log"
}

index_bench() {
  local sorted=$1 impl=$2 block=$3 queries=$4 repeats=${5:-3}
  rm -f "$sorted.idx"
  echo "### index impl=$impl file=$(basename "$sorted") block=$block queries=$queries" >> "$index_log"
  "$java_bin" -Xms2g -Xmx2g -cp "$jar" org.lab.extmem.bench.IndexBench \
    --sorted="$sorted" --impl="$impl" --block="$block" --queries="$queries" \
    --warmup=1 --repeats="$repeats" --rebuild=true \
    | grep -E '^(BUILD|RESULT)' | tee -a "$index_log"
}

echo "== данные =="
generate random-4m.bin 4000000 random
generate unique-4m.bin 4000000 unique
generate random-16m.bin 16000000 random
generate unique-16m.bin 16000000 unique
generate random-64m.bin 64000000 random
generate unique-64m.bin 64000000 unique

echo "== сортировка 64 МБ =="
sort_bench naive "$data/random-4m.bin" 8m 64 sort
sort_bench optimized "$data/random-4m.bin" 8m 2 sort
sort_bench optimized "$data/random-4m.bin" 8m 64 sort
sort_bench optimized "$data/random-4m.bin" 8m 64 selection
sort_bench optimized "$data/random-4m.bin" 12m 64 selection
sort_bench optimized "$data/random-4m.bin" 1m 16 sort
sort_bench optimized "$data/random-4m.bin" 1m 64 sort

echo "== сортировка 256 МБ =="
sort_bench naive "$data/random-16m.bin" 32m 64 sort
sort_bench optimized "$data/random-16m.bin" 32m 2 sort
sort_bench optimized "$data/random-16m.bin" 32m 64 sort
sort_bench optimized "$data/random-16m.bin" 32m 64 selection
sort_bench optimized "$data/random-16m.bin" 48m 64 selection
sort_bench optimized "$data/random-16m.bin" 8m 8 sort
sort_bench optimized "$data/random-16m.bin" 8m 64 sort

echo "== сортировка 1 ГБ =="
sort_bench optimized "$data/random-64m.bin" 64m 2 sort
sort_bench optimized "$data/random-64m.bin" 64m 64 sort
sort_bench optimized "$data/random-64m.bin" 64m 64 selection
sort_bench optimized "$data/random-64m.bin" 64m 64 sort 0 1
sort_bench naive "$data/random-64m.bin" 64m 64 sort 0 1

echo "== сортируем unique-файлы для индекса =="
sort_bench optimized "$data/unique-4m.bin" 8m 64 sort 0 1
sort_bench optimized "$data/unique-16m.bin" 32m 64 sort 0 1
sort_bench optimized "$data/unique-64m.bin" 64m 64 sort 0 1

echo "== поиск 64 МБ =="
for impl in memory naive; do
  index_bench "$out/sorted-unique-4m.bin" "$impl" 64k 200000
done
for block in 4k 16k 64k 256k; do
  index_bench "$out/sorted-unique-4m.bin" index "$block" 200000
done

echo "== поиск 256 МБ =="
for impl in memory naive; do
  index_bench "$out/sorted-unique-16m.bin" "$impl" 64k 200000
done
for block in 4k 16k 64k 256k; do
  index_bench "$out/sorted-unique-16m.bin" index "$block" 200000
done

echo "== поиск 1 ГБ =="
index_bench "$out/sorted-unique-64m.bin" naive 64k 100000 2
for block in 4k 64k; do
  index_bench "$out/sorted-unique-64m.bin" index "$block" 100000 2
done

if [[ "${RUN_JMH:-1}" != "0" ]]; then
  echo "== JMH =="
  (cd "$root" && "$gradle_bin" jmh)
  cp "$root/build/results/jmh/results.json" "$root/report/raw/jmh-results.json"
fi

echo "готово: $sort_log, $index_log"
