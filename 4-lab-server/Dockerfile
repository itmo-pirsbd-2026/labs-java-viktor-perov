# Multi-stage сборка: Java/gRPC distribution -> JRE runtime.
# В 4-lab движок — Java-stub; реальный native/Panama подключается в course-work.

FROM eclipse-temurin:25-jdk AS java-build

WORKDIR /src
COPY gradlew gradlew.bat settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY src ./src
RUN chmod +x gradlew \
    && ./gradlew --no-daemon installDist

FROM eclipse-temurin:25-jre

WORKDIR /app
COPY --from=java-build /src/build/install/4-lab-server /app

ENV CAPACITY_BIND=0.0.0.0 \
    CAPACITY_PORT=8080

EXPOSE 8080
ENTRYPOINT ["/app/bin/4-lab-server"]
