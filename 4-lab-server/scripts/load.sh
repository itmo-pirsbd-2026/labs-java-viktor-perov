#!/usr/bin/env bash
# Нагрузочный gRPC smoke против уже запущенного сервера.
# Использование: scripts/load.sh [host:port] [spec.yaml] [requests] [concurrency]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TARGET="${1:-127.0.0.1:18080}"
SPEC="${2:-$ROOT/examples/capacity-spec.yaml}"
REQUESTS="${3:-2000}"
CONCURRENCY="${4:-32}"
cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon -q loadClient \
  -Ptarget="$TARGET" -Pspec="$SPEC" \
  -Prequests="$REQUESTS" -Pconcurrency="$CONCURRENCY"
