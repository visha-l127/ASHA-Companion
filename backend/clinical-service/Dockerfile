# clinical-service - multi-stage build (Phase 3.22)
# Build context is this service directory only (see docker-compose.yml).
# No secrets are baked into the image: every credential is injected at
# container runtime through environment variables (see DEPLOYMENT.md).
# Base images are Eclipse Temurin (multi-arch, incl. linux/arm64 for the
# OCI Always Free ARM VM). Tag/arch availability was NOT verified against a
# registry in the authoring environment (no Docker CLI there); verify with
# `docker build` / `docker manifest inspect` where Docker exists.

# ---- Build stage: JDK 17 + Maven wrapper ----
FROM eclipse-temurin:17-jdk-jammy AS build
WORKDIR /build

# curl + unzip are what the Maven wrapper script uses to download and
# unpack the Maven distribution; install them explicitly rather than
# relying on base-image contents.
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl ca-certificates unzip \
 && rm -rf /var/lib/apt/lists/*

# Copy only the build definition first so the dependency layer stays cached
# until pom.xml or the wrapper changes.
COPY mvnw ./
COPY .mvn ./.mvn
COPY pom.xml ./
# mvnw is not executable on every checkout (notably Windows), so chmod it.
# go-offline is best-effort cache warming only: if it cannot resolve every
# plugin/dependency offline, the package step below still fetches the rest.
RUN chmod +x mvnw \
 && (./mvnw -B -q dependency:go-offline -DskipTests || true)

COPY src ./src
# Tests are deliberately skipped in the image build; they run in the
# isolated snapshot / CI step before deployment (see DEPLOYMENT.md).
RUN chmod +x mvnw \
 && ./mvnw -B -DskipTests package

# ---- Runtime stage: JRE 17 only ----
FROM eclipse-temurin:17-jre-jammy AS runtime
WORKDIR /app

# curl is installed explicitly for the HEALTHCHECK below; do not rely on
# whatever tools the base image happens to ship.
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system --gid 10001 asha \
 && useradd --system --uid 10001 --gid asha --home-dir /app --shell /usr/sbin/nologin asha

# Spring Boot repackaging leaves exactly one executable .jar in target/
# (the pre-repackage archive is renamed to .jar.original).
COPY --from=build --chown=asha:asha /build/target/*.jar /app/app.jar

USER asha
EXPOSE 8084
ENV SERVER_PORT=8084 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0"

# Actuator health is exposed by every service (management.endpoints.web.
# exposure.include includes health, show-details=never).
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
  CMD curl -fsS http://localhost:8084/actuator/health || exit 1

# sh -c so JAVA_OPTS from the environment is honoured; exec keeps java as
# PID 1 so it receives SIGTERM from `docker compose stop` directly.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
