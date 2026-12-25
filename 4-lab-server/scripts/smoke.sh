#!/usr/bin/env bash
# In-process gRPC analytic smoke: version/metrics/Plan.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SPEC="${1:-$ROOT/examples/capacity-spec.yaml}"
cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon -q smoke -Pmode=analytic -Pspec="$SPEC"
