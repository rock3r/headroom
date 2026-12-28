# The hub as a container image. README.md in this folder says how to build and run it.
# The SQLite library needs glibc, so this cannot be Alpine.
FROM eclipse-temurin:21-jre-noble

# Without RUN, one computer can build the image for another kind of processor.
WORKDIR /data
COPY server /opt/headroom-hub

ENV HEADROOM_HUB_DATA=/data \
    HEADROOM_HUB_KEY_FILE=/run/secrets/headroom-hub-key
USER 1000:1000
EXPOSE 8750
ENTRYPOINT ["/opt/headroom-hub/bin/server"]
