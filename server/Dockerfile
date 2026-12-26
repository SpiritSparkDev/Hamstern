# --- Build ---
FROM gradle:8.14.3-jdk21 AS build
WORKDIR /src
COPY settings.gradle.kts build.gradle.kts ./
RUN gradle --no-daemon dependencies -q > /dev/null || true
COPY src ./src
RUN gradle --no-daemon installDist -x test

# --- Laufzeit ---
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --user-group --home /app app \
    && mkdir -p /data && chown app /data
WORKDIR /app
COPY --from=build /src/build/install/hamstern-server/ /app/
COPY start.sh /app/start.sh
ENV PORT=8080 DATA_DIR=/data JAVA_OPTS="-XX:MaxRAMPercentage=75 -Djava.awt.headless=true"
EXPOSE 8080
VOLUME ["/data"]
# start.sh gibt die root-Rechte ab, bevor der Server läuft.
ENTRYPOINT ["/app/start.sh"]
