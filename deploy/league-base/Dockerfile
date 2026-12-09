# The shared base of every league image. Build context: league-server/build/install/league-server
FROM eclipse-temurin:21-jre-alpine
RUN adduser -D -u 10001 league && mkdir /data && chown league /data
# The libraries may be private on the build machine; the unprivileged user must be able to read them.
COPY --chown=league lib/ /app/
ENV DATA_DIR=/data BIND_ADDRESS=0.0.0.0 JAVA_TOOL_OPTIONS=-Xmx128m
USER 10001
CMD ["java", "-jar", "/app/league-server.jar"]
