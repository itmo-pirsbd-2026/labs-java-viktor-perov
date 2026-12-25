#!/usr/bin/env bash
# Собирает Java/gRPC-классы через Gradle. Native-библиотека — отдельно.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [ "${SKIP_NATIVE:-0}" != "1" ]; then
  "$ROOT/scripts/build-native.sh"
fi

exec "$ROOT/gradlew" --no-daemon -PskipNative classes
