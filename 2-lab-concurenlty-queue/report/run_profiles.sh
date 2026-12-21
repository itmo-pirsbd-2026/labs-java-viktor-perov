#!/usr/bin/env bash
# Записывает JFR-профили JMH-группы и строит флеймграфы SVG.
# Использование: report/run_profiles.sh [путь/к/jmh-jar]
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
jar="${1:-$root/build/libs/2-lab-concurenlty-queue-1.0-SNAPSHOT-jmh.jar}"
java_bin="${JAVA:-java}"
jfr_bin="${JFR:-}"
if [[ -z "$jfr_bin" && -n "${JAVA_HOME:-}" ]]; then
  jfr_bin="$JAVA_HOME/bin/jfr"
fi
if [[ -z "$jfr_bin" ]]; then
  jfr_bin="$(command -v jfr || true)"
fi
if [[ -z "$jfr_bin" ]]; then
  echo "jfr not found: set JFR or JAVA_HOME" >&2
  exit 1
fi
if [[ ! -f "$jar" ]]; then
  echo "missing jar: $jar (run: gradle jmhJar)" >&2
  exit 1
fi

out="$root/report/profiling"
mkdir -p "$out"
log="$out/records.txt"
: > "$log"

record() {
  local impl=$1 bench=$2 name=$3 color=$4
  echo "### $name: $impl, $bench" | tee -a "$log"
  "$java_bin" -Djava.io.tmpdir="${TMPDIR:-/tmp}" -Djmh.ignoreLock=true -jar "$jar" \
    -f 1 -wi 1 -i 1 -w 1s -r 3s -p impl="$impl" \
    -jvmArgsPrepend "-Xms2g -Xmx2g -XX:StartFlightRecording=filename=$out/$name.jfr,settings=profile,dumponexit=true" \
    "org.lab.queue.bench.QueueThroughputBenchmark.$bench" \
    | grep -E 'QueueThroughputBenchmark' | tee -a "$log"
  JFR="$jfr_bin" python3 "$root/report/flamegraph.py" \
    --jfr "$out/$name.jfr" \
    --out "$out/flame-$name.svg" \
    --title "$impl, $bench" \
    --color "$color" \
    --thread-prefix "org.lab.queue.bench" | tee -a "$log"
}

record LOCKED p4c4 locked-4p4c "#2a78d6"
record LINKED p4c4 linked-4p4c "#eb6834"
record RING p4c4 ring-4p4c "#1b9e77"
record LOCKED p1c1 locked-1p1c "#2a78d6"
record LINKED p1c1 linked-1p1c "#eb6834"
record RING p1c1 ring-1p1c "#1b9e77"

echo "profiles written to $out"
