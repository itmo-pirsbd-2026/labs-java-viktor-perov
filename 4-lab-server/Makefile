# Единая точка запуска лабораторной 4.
#
#   make help          — список целей
#   make test          — Go native + Java-тесты
#   make full          — Java + Go + ephemeral PostgreSQL (testcontainers) + план
#   make compose-full  — то же в Docker Compose (Go внутри Java-образа)
#   make compose-devdb — Compose + долгоживущий dev PostgreSQL (profile devdb)

SHELL := /bin/bash
JAVA_HOME ?= /Applications/GoLand.app/Contents/jbr/Contents/Home
PORT ?= 18080
# Движок подключается как опубликованный Go-модуль.
ENGINE_VERSION ?= v0.1.1
SPEC ?= examples/short_hl_spec.yaml

# Colima не создаёт /var/run/docker.sock; Docker Desktop — создаёт.
DOCKER_SOCKET ?= $(shell if [ -S "$$HOME/.colima/default/docker.sock" ]; then echo "$$HOME/.colima/default/docker.sock"; else echo "/var/run/docker.sock"; fi)
DOCKER_HOST ?= $(shell if [ -S "$$HOME/.colima/default/docker.sock" ]; then echo "unix://$$HOME/.colima/default/docker.sock"; else echo ""; fi)

export JAVA_HOME
export DOCKER_SOCKET
ifneq ($(strip $(DOCKER_HOST)),)
export DOCKER_HOST
# testcontainers-go монтирует docker.sock в Ryuk; для Colima/удалённого Docker
# нужен путь сокета внутри Docker-host, а не хостовый /Users/.../.colima/...
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE ?= /var/run/docker.sock
endif

.PHONY: help up native build test run full analytic bench compose-up compose-full compose-devdb compose-down ci engine-update clean

help:
	@printf '%s\n' \
	  'make up            — Docker Compose: Java + Go + ephemeral PostgreSQL (full)' \
	  'make native        — собрать Go c-shared (libcapacity)' \
	  'make build         — native + Java classes' \
	  'make test          — собрать и прогнать Java-тесты' \
	  'make run           — gRPC-сервер на :$(PORT) (full mode разрешён)' \
	  'make full          — Java → Panama → Go → PostgreSQL (testcontainers) + отчёт' \
	  'make analytic      — быстрый gRPC analytic-план без Docker' \
	  'make bench         — нагрузка на уже запущенный сервер' \
	  'make compose-up    — Docker Compose: Java-сервис (analytic по умолчанию)' \
	  'make compose-full  — Docker Compose + full mode через host Docker socket' \
	  'make compose-devdb — Compose + долгоживущий dev postgres (profile devdb)' \
	  'make compose-down  — остановить Compose' \
	  'make ci            — native + тесты без Docker (как в CI)' \
	  'make engine-update — обновить версию Go-модуля движка' \
	  'make clean         — удалить build/'

up: compose-full

native:
	./scripts/build-native.sh

build: native
	SKIP_NATIVE=1 ./scripts/build.sh

test:
	./scripts/test.sh

run: build
	CAPACITY_PORT=$(PORT) CAPACITY_ALLOW_FULL_MODE=true ./scripts/run.sh

full: build
	CAPACITY_PORT=$(PORT) CAPACITY_ALLOW_FULL_MODE=true ./scripts/full-smoke.sh $(abspath $(SPEC))

analytic: build
	./scripts/smoke.sh $(abspath $(SPEC))

bench:
	./scripts/load.sh 127.0.0.1:$(PORT) $(SPEC) 2000 32

compose-up:
	CAPACITY_PORT=$(PORT) docker compose up --build

compose-full:
	CAPACITY_PORT=$(PORT) CAPACITY_ALLOW_FULL_MODE=true docker compose up --build

compose-devdb:
	CAPACITY_PORT=$(PORT) docker compose --profile devdb up --build

compose-down:
	docker compose down

ci:
	./scripts/build-native.sh
	./scripts/test.sh

engine-update:
	cd native && go get github.com/mgfallen/init-capacity-planner@$(ENGINE_VERSION) && go mod tidy

clean:
	rm -rf build
