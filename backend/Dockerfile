# Trigrid backend — multi-stage production image (Phase 12).
# Build:  docker build -t trigrid-backend:1.0.0 backend/
# Runtime config is environment-only; the prod profile is forced here so a
# container can never boot with dev defaults (application-prod.yml has no
# secret defaults and the app fails fast when they are missing).

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS runtime
RUN apk add --no-cache wget \
    && addgroup -S trigrid && adduser -S trigrid -G trigrid
WORKDIR /app
COPY --from=build /build/target/trigrid-backend-*.jar app.jar
USER trigrid
EXPOSE 8080

ENV SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8080
# NOTE: application.yml reads the port from ${PORT:8080}; keep both in sync.
ENV PORT=8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD wget -qO- http://127.0.0.1:8080/actuator/health >/dev/null 2>&1 || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
