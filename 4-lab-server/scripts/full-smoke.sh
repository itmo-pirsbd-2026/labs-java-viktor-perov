#!/usr/bin/env bash
# In-process gRPC full smoke на Java-stub движке (без Docker).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SPEC="${1:-$ROOT/examples/short_hl_spec.yaml}"
cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon -q smoke -Pmode=full -Pspec="$SPEC"
