# ==============================================================================
# INgrid Backend - Multi-stage Container Build
# Scala 3 / http4s / Circe
# ==============================================================================

# ------------------------------------------------------------------------------
# Stage 1: Build Application and Extract Dependencies
# ------------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21-alpine AS builder

WORKDIR /app

# Cache dependency layer
COPY pom.xml .
RUN mvn dependency:go-offline -B || true

# Compile and package application
COPY src ./src
RUN mvn clean package dependency:copy-dependencies -DskipTests

# ------------------------------------------------------------------------------
# Stage 2: Minimal Hardened Runtime Image
# ------------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine

ARG API_VERSION=0.3.0
LABEL de.htwg.ingrid.api-version="${API_VERSION}"
LABEL maintainer="HTWG INgrid Team"

WORKDIR /app

# Install curl for container healthcheck
RUN apk add --no-cache curl

# Create unprivileged system user
RUN addgroup -S ingrid && adduser -S ingrid -G ingrid
USER ingrid

# Copy compiled jar and dependencies
COPY --from=builder /app/target/ingrid-backend-*.jar /app/app.jar
COPY --from=builder /app/target/dependency /app/lib

ENV INGRID_PORT=8080
ENV INGRID_HOST=0.0.0.0

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=3 \
  CMD curl -f http://localhost:8080/api/v1/plans || exit 1

ENTRYPOINT ["java", "-cp", "/app/app.jar:/app/lib/*", "ingrid.Main"]
