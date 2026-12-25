#!/usr/bin/env bash
# Собирает Go-движок в C-разделяемую библиотеку для Panama.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/native"

case "$(uname -s)" in
  Darwin) LIB="libcapacity.dylib" ;;
  Linux)  LIB="libcapacity.so" ;;
  *) echo "unsupported OS: $(uname -s)" >&2; exit 1 ;;
esac

if [ ! -f go.sum ]; then
  echo "go.sum is missing; trying to resolve dependencies (needs module cache or network)" >&2
  go mod tidy -e
fi

mkdir -p "$ROOT/build/native"
CGO_ENABLED=1 go build -buildmode=c-shared -trimpath \
  -o "$ROOT/build/native/$LIB" .

echo "built $ROOT/build/native/$LIB"
if command -v nm >/dev/null 2>&1; then
  nm -gU "$ROOT/build/native/$LIB" 2>/dev/null | grep -E 'Capacity(Version|Plan|StringFree)' || true
fi
