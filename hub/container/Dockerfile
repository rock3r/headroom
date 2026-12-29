# The hub as a container image. hub/README.md says how to build and run it.
# The SQLite library needs glibc, so this cannot be Alpine.
FROM eclipse-temurin:21-jre-noble

# Without RUN, one computer can build the image for another kind of processor.
WORKDIR /data
COPY lib /opt/headroom-hub/lib
COPY release /opt/headroom-hub/release
COPY root.txt /opt/headroom-hub/

ENV HEADROOM_HUB_DATA=/data \
    HEADROOM_HUB_KEY_FILE=/run/secrets/headroom-hub-key
USER 1000:1000
EXPOSE 8750
# The launcher checks the server in the image, starts it, and replaces it with newer ones.
ENTRYPOINT ["java", "-Xmx64m", "-cp", "/opt/headroom-hub/lib/*", \
    "dev.sebastiano.headroom.hub.launcher.MainKt", "/opt/headroom-hub"]
