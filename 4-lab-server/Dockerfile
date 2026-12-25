# Multi-stage сборка: Go c-shared -> Java/gRPC distribution -> JRE runtime.
#
# Контекст сборки — каталог 4-lab-server. Движок скачивается как Go-модуль
# на стадии native; при docker build нужен доступ к GitHub/Go proxy.

FROM golang:1.27-bookworm AS native

WORKDIR /src
COPY native /src/itmo-java-course/4-lab-server/native
WORKDIR /src/itmo-java-course/4-lab-server/native
RUN mkdir -p /out \
    && CGO_ENABLED=1 go build -buildmode=c-shared -trimpath \
         -o /out/libcapacity.so .

FROM eclipse-temurin:25-jdk AS java-build

WORKDIR /src
COPY gradlew gradlew.bat settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY src ./src
RUN chmod +x gradlew \
    && ./gradlew --no-daemon -PskipNative installDist

FROM eclipse-temurin:25-jre

WORKDIR /app
COPY --from=java-build /src/build/install/4-lab-server /app
COPY --from=native /out/libcapacity.so /app/lib/libcapacity.so

ENV CAPACITY_BIND=0.0.0.0 \
    CAPACITY_PORT=8080 \
    CAPACITY_ENGINE_LIB=/app/lib/libcapacity.so \
    CAPACITY_MAX_SYNC_TIMEOUT_MS=900000

EXPOSE 8080
ENTRYPOINT ["/app/bin/4-lab-server"]
