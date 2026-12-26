# Stage 1: Build Spring Boot executable JAR
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
COPY config ./config
COPY libs/common-observability/build.gradle ./libs/common-observability/build.gradle
COPY services/notification-service/build.gradle ./services/notification-service/build.gradle
COPY libs/common-observability/src ./libs/common-observability/src
COPY services/notification-service/src ./services/notification-service/src

RUN chmod +x gradlew && \
    ./gradlew :services:notification-service:bootJar --no-daemon -x test -x checkstyleMain -x checkstyleTest && \
    find services/notification-service/build/libs -maxdepth 1 -name '*.jar' ! -name '*-plain.jar' -exec cp {} /workspace/app.jar \;

# Stage 2: Minimal non-root runtime image
FROM eclipse-temurin:21-jre-alpine AS runtime
RUN apk add --no-cache curl && \
    addgroup -S appgroup && adduser -S appuser -G appgroup

WORKDIR /app
COPY --from=builder /workspace/app.jar /app/app.jar
RUN chown appuser:appgroup /app/app.jar

USER appuser
EXPOSE 8086

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=5 \
    CMD curl -fsS http://localhost:8086/actuator/health/readiness || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]
