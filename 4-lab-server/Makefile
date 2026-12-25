# Единая точка запуска лабораторной 4: gRPC-сервер с Java-stub движка.
#
#   make help          — список целей
#   make test          — Java-тесты
#   make run           — gRPC-сервер на :18080
#   make full          — full smoke на stub-движке (без Docker)
#   make compose-up    — Docker Compose: Java/gRPC-сервис
#   make compose-devdb — Compose + долгоживущий dev PostgreSQL (profile devdb)

SHELL := /bin/bash
JAVA_HOME ?= /Applications/GoLand.app/Contents/jbr/Contents/Home
PORT ?= 18080
SPEC ?= examples/short_hl_spec.yaml

export JAVA_HOME

.PHONY: help up build test run full analytic bench compose-up compose-full compose-devdb compose-down ci clean

help:
	@printf '%s\n' \
	  'make up            — Docker Compose: Java/gRPC-сервис' \
	  'make build         — Java/gRPC classes' \
	  'make test          — Java-тесты' \
	  'make run           — gRPC-сервер на :$(PORT)' \
	  'make full          — full smoke на stub (без Docker)' \
	  'make analytic      — gRPC analytic smoke' \
	  'make bench         — нагрузка на уже запущенный сервер' \
	  'make compose-up    — Docker Compose: Java/gRPC-сервис' \
	  'make compose-full  — alias compose-up (движок — stub)' \
	  'make compose-devdb — Compose + долгоживущий dev postgres' \
	  'make compose-down  — остановить Compose' \
	  'make ci            — сборка + тесты' \
	  'make clean         — удалить build/'

up: compose-up

build:
	./scripts/build.sh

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

compose-full: compose-up

compose-devdb:
	CAPACITY_PORT=$(PORT) docker compose --profile devdb up --build

compose-down:
	docker compose down

ci:
	./scripts/build.sh
	./scripts/test.sh

clean:
	rm -rf build
