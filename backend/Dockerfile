# Stage 1: Build Spring Boot fat JAR with Gradle + Java 21
FROM gradle:9.3.1-jdk21 AS builder
WORKDIR /workspace
COPY settings.gradle.kts build.gradle.kts ./
COPY src ./src
RUN gradle --no-daemon bootJar

# Stage 2: Minimal non-root JRE 21 runtime
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S ccms && adduser -S ccms -G ccms
WORKDIR /app
COPY --from=builder /workspace/build/libs/*.jar /app/ccms-backend.jar
RUN mkdir -p /app/ccms-recordings-storage && chown -R ccms:ccms /app
USER ccms

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/ccms-backend.jar"]
