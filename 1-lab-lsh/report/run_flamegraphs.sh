#!/usr/bin/env bash
# Строит CPU- и alloc-флеймграфы для baseline и optimized.
# Нужны ASYNC_PROFILER_LIB и FLAMEGRAPH_PL, пример запуска есть в README.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
jar="${1:-$root/build/libs/1-lab-lsh-1.0-SNAPSHOT-jmh.jar}"
java_bin="${JAVA:-java}"
out="$root/report/flamegraphs"
raw="$out/raw"

: "${ASYNC_PROFILER_LIB:?set ASYNC_PROFILER_LIB to libasyncProfiler.dylib}"
: "${FLAMEGRAPH_PL:?set FLAMEGRAPH_PL to flamegraph.pl}"

mkdir -p "$raw"

run() {
  local impl=$1 event=$2 seconds=$3 name=$4 countname=$5 title=$6
  local warmup=5
  if [[ "$event" == "alloc" ]]; then
    warmup=3
  fi
  "$java_bin" -agentpath:"$ASYNC_PROFILER_LIB=start,event=$event,file=$raw/$name.collapsed,output=collapsed" \
    -Xms2g -Xmx2g -cp "$jar" org.lab.lsh.bench.LoadTest impl="$impl" k=12 dataset=200000 \
    threads=1 duration="$seconds" warmup="$warmup" >/dev/null
  perl "$FLAMEGRAPH_PL" --title "$title" --countname "$countname" --colors java --width 1100 \
    "$raw/$name.collapsed" > "$out/$name.svg"
}

run BASELINE cpu 15 baseline-cpu "сэмплы" "CPU: baseline, 200k, k=12"
run OPTIMIZED cpu 15 optimized-cpu "сэмплы" "CPU: optimized, 200k, k=12"
run BASELINE alloc 10 baseline-alloc "байты" "Аллокации: baseline, 200k, k=12"
run OPTIMIZED alloc 10 optimized-alloc "байты" "Аллокации: optimized, 200k, k=12"
