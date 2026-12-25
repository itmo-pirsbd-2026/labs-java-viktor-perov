#!/usr/bin/env bash
# In-process gRPC full smoke: реальный PostgreSQL в testcontainers + pgbench.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SPEC="${1:-$ROOT/examples/short_hl_spec.yaml}"

# testcontainers-go не читает docker context; для Colima выставляем сокет.
if [ -z "${DOCKER_HOST:-}" ] && [ -S "$HOME/.colima/default/docker.sock" ]; then
  export DOCKER_HOST="unix://$HOME/.colima/default/docker.sock"
fi
if [ -n "${DOCKER_HOST:-}" ] && [[ "${DOCKER_HOST}" == *colima* ]]; then
  export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE="${TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE:-/var/run/docker.sock}"
fi
if ! docker info >/dev/null 2>&1; then
  echo "Docker is not available; start Colima/Docker Desktop first" >&2
  exit 3
fi

cd "$ROOT"
exec "$ROOT/gradlew" --no-daemon -q smoke -Pmode=full -Pspec="$SPEC"
