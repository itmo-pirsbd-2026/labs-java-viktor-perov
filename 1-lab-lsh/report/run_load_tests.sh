#!/usr/bin/env bash
# Запускает нагрузочные сценарии и пишет RESULT в report/raw/load-tests.txt.
# Использование: report/run_load_tests.sh [путь/к/jmh-jar]
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
jar="${1:-$root/build/libs/1-lab-lsh-1.0-SNAPSHOT-jmh.jar}"
java_bin="${JAVA:-java}"
out="$root/report/raw/load-tests.txt"

if [[ ! -f "$jar" ]]; then
  echo "missing jar: $jar (run: gradle jmhJar)" >&2
  exit 1
fi

: > "$out"

run() {
  echo "### LoadTest $*" | tee -a "$out"
  "$java_bin" -Xms2g -Xmx2g -cp "$jar" org.lab.lsh.bench.LoadTest "$@" \
    | grep -E '^(LoadTest|RESULT)' | tee -a "$out"
}

for impl in BASELINE OPTIMIZED; do
  # Чтение, k=12.
  run impl="$impl" k=12 dataset=200000 threads=1,4,8 duration=10 warmup=3
  # Чтение, k=32: хеш-таблица.
  run impl="$impl" k=32 dataset=200000 threads=8 duration=10 warmup=3
  # Смешанная нагрузка: 5% записей.
  run impl="$impl" k=12 dataset=200000 threads=8 duration=10 warmup=3 writePercent=5
done

echo "results written to $out"
