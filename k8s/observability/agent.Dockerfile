FROM eclipse-temurin:25-jre-alpine
USER 0:0
RUN mkdir -p /agent && chmod 0755 /agent
COPY --chown=0:0 opentelemetry-javaagent-2.33.1.jar /agent/opentelemetry-javaagent.jar
RUN chown 0:0 /agent /agent/opentelemetry-javaagent.jar \
    && chmod 0755 /agent \
    && chmod 0444 /agent/opentelemetry-javaagent.jar
USER 10001:10001
RUN test "$(id -u)" = 10001 && test "$(id -g)" = 10001 \
    && test -x /agent && test ! -w /agent \
    && test -r /agent/opentelemetry-javaagent.jar \
    && test ! -w /agent/opentelemetry-javaagent.jar \
    && sha256sum /agent/opentelemetry-javaagent.jar
