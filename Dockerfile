# syntax=docker/dockerfile:1.6
# ------------------------------------------------------------------------------
# Stage 1 — build
# ------------------------------------------------------------------------------
FROM eclipse-temurin:17-jdk-alpine AS builder

WORKDIR /build

# Copy build descriptors first so Docker layer cache survives source edits.
COPY pom.xml ./
COPY .mvn/ .mvn/
COPY mvnw ./
RUN chmod +x mvnw

# Pre-fetch dependencies — this layer rebuilds only when pom.xml changes.
RUN ./mvnw -B -q dependency:go-offline

# Now bring in the source and compile.
COPY src/ src/
RUN ./mvnw -B -q clean package -DskipTests \
 && cp target/epmm-pm-certify-*.jar /build/app.jar

# ------------------------------------------------------------------------------
# Stage 2 — runtime
# ------------------------------------------------------------------------------
FROM eclipse-temurin:17-jre-alpine

# Run as non-root.
RUN addgroup -S epmm && adduser -S epmm -G epmm

# Time zone — Asia/Taipei to match application.yaml jackson + hibernate config.
RUN apk add --no-cache tzdata curl \
 && cp /usr/share/zoneinfo/Asia/Taipei /etc/localtime \
 && echo "Asia/Taipei" > /etc/timezone

# /tmp must be writable for HeapDumpOnOutOfMemoryError + Tomcat scratch.
RUN mkdir -p /app /tmp \
 && chown -R epmm:epmm /app /tmp

WORKDIR /app
COPY --from=builder --chown=epmm:epmm /build/app.jar /app/app.jar

USER epmm

# K8s probes hit /actuator/health/* — exposed on 8080 per application.yaml §3.
EXPOSE 8080

# Default JVM flags. Real production flags are injected via JAVA_TOOL_OPTIONS
# in deployment.yaml (v23 §4) so Ops can tune without rebuilding the image.
# Anything passed by the deployment is APPENDED, not replacing these.
ENV JAVA_OPTS="" \
    SPRING_PROFILES_ACTIVE="prod"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]