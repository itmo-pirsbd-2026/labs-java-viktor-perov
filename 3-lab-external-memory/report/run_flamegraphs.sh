#!/usr/bin/env bash
# Снимает флеймграфы: CPU — JMH + async-profiler, I/O — IoProfiler.
# Использование: report/run_flamegraphs.sh
# Переменные:
#   ASPROF_LIB  — путь к libasyncProfiler.dylib/.so (иначе ищется в PATH/Homebrew)
#   JAVA, GRADLE, GRADLE_ARGS (например, --offline)
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
java_bin="${JAVA:-java}"
gradle_bin="${GRADLE:-gradle}"
if [[ -z "${JAVA_HOME:-}" && -n "${JAVA:-}" ]]; then
  # Gradle ищет JVM через JAVA_HOME; выводим его из явного JAVA.
  JAVA_HOME="$(cd "$(dirname "$java_bin")/.." && pwd)"
  export JAVA_HOME
fi
gradle_args="${GRADLE_ARGS:-}"
jar="$root/build/libs/3-lab-external-memory-1.0-SNAPSHOT.jar"
flame="$root/report/raw/flame"
out="$root/report/raw/out"
data_cpu="$root/report/raw/data/random-64m.bin"
data_io="$root/report/raw/data/random-16m.bin"
async_dir="$flame/async"

mkdir -p "$flame" "$out"
if [[ ! -f "$jar" ]]; then
  (cd "$root" && "$gradle_bin" $gradle_args jar)
fi

asprof_lib="${ASPROF_LIB:-}"
if [[ -z "$asprof_lib" ]]; then
  for candidate in /opt/homebrew/lib/libasyncProfiler.dylib \
                   /usr/local/lib/libasyncProfiler.dylib \
                   /opt/homebrew/lib/libasyncProfiler.so \
                   /usr/local/lib/libasyncProfiler.so; do
    if [[ -f "$candidate" ]]; then
      asprof_lib="$candidate"
      break
    fi
  done
fi
if [[ -z "$asprof_lib" ]] && command -v asprof >/dev/null 2>&1; then
  prefix="$(cd "$(dirname "$(command -v asprof)")/.." && pwd)"
  for candidate in "$prefix/lib/libasyncProfiler.dylib" "$prefix/lib/libasyncProfiler.so"; do
    if [[ -f "$candidate" ]]; then
      asprof_lib="$candidate"
      break
    fi
  done
fi
if [[ -z "$asprof_lib" || ! -f "$asprof_lib" ]]; then
  echo "async-profiler library not found." >&2
  echo "Set ASPROF_LIB=/path/to/libasyncProfiler.dylib (or .so)." >&2
  exit 1
fi
echo "async-profiler: $asprof_lib"

if [[ ! -f "$data_cpu" ]]; then
  "$java_bin" -cp "$jar" org.lab.extmem.bench.DataGen \
    --out="$data_cpu" --records=64000000 --pattern=random
fi
if [[ ! -f "$data_io" ]]; then
  "$java_bin" -cp "$jar" org.lab.extmem.bench.DataGen \
    --out="$data_io" --records=16000000 --pattern=random
fi

echo "== CPU: JMH + async-profiler =="
rm -rf "$async_dir"
mkdir -p "$async_dir"
(
  cd "$root"
  EXTMEM_INPUT="$data_cpu" EXTMEM_OUTPUT_DIR="$out" \
    "$gradle_bin" $gradle_args jmh \
    -PjmhIncludes=SortBenchmark \
    "-PjmhProfiler=async:libPath=$asprof_lib;output=collapsed;dir=$async_dir;event=cpu;interval=5000000"
)

naive_csv="$(find "$async_dir" -path '*impl-NAIVE*' -name 'collapsed-cpu.csv' | head -1)"
optimized_csv="$(find "$async_dir" -path '*impl-OPTIMIZED*' -name 'collapsed-cpu.csv' | head -1)"
if [[ -z "$naive_csv" || -z "$optimized_csv" ]]; then
  echo "collapsed profiles not found under $async_dir" >&2
  exit 1
fi
# collapsed-файлы уже лежат в report/raw/flame/async; копии не нужны.

echo "== I/O: IoProfiler =="
: > "$flame/profiles.txt"
profile_io() {
  local impl=$1 input=$2 memory=$3 io_folded=$4
  echo "### profile $impl $(basename "$input") (io)" | tee -a "$flame/profiles.txt"
  "$java_bin" -Xms2g -Xmx2g -cp "$jar" org.lab.extmem.bench.FlameProbe \
    --input="$input" --output="$out/flame-$impl-io.bin" --impl="$impl" \
    --memory="$memory" --fanin=64 --io=1m --strategy=sort \
    --io-folded="$io_folded" \
    | grep -E '^RESULT' | tee -a "$flame/profiles.txt"
}

profile_io naive "$data_io" 32m "$flame/naive-io.folded"
profile_io optimized "$data_io" 32m "$flame/optimized-io.folded"

python3 "$root/report/generate_flamegraphs.py" \
  --naive-async "$naive_csv" --optimized-async "$optimized_csv"
