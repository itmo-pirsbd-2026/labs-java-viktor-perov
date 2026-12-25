#!/usr/bin/env bash
# Собирает Java/gRPC-классы через Gradle. Движок в 4-lab — Java-stub.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon classes
