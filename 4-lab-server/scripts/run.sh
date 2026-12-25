#!/usr/bin/env bash
# Запускает gRPC-сервер через Gradle.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon run
