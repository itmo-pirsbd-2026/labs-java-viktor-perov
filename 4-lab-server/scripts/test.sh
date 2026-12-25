#!/usr/bin/env bash
# Запускает JUnit 5 через Gradle.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon test
