#!/usr/bin/env bash
# Starts a hub from an image, and then from a newer image with the same data, if there is one.
#
#   scripts/hub-image-test.sh OLD_IMAGE [NEW_IMAGE]
#
# It uses the settings of hub/container/compose.yaml that limit what the hub may do.
set -euo pipefail

old="$1"
new="${2:-}"
name=headroom-hub-test
port=18750
folder="$(mktemp -d)"

cleanup() {
  docker rm --force "$name" > /dev/null 2>&1 || true
  rm -rf "$folder"
}
trap cleanup EXIT

fail() {
  echo "$1" >&2
  docker logs "$name" >&2 || true
  exit 1
}

# Reads the whole log first. In a pipe, grep -q ends at the first match, docker logs then fails, and
# pipefail makes that look like "not found".
log_has() { [[ "$(docker logs "$name" 2>&1)" == *"$1"* ]]; }

mkdir -m 700 "$folder/data" "$folder/key"
(umask 077 && openssl rand -base64 32 > "$folder/key/headroom-hub-key")

start() {
  docker run --detach --name "$name" --user "$(id -u):$(id -g)" \
    --publish "127.0.0.1:$port:8750" --env HEADROOM_HUB_ADDRESSES=127.0.0.1 \
    --volume "$folder/data:/data" \
    --volume "$folder/key/headroom-hub-key:/run/secrets/headroom-hub-key:ro" \
    --read-only --tmpfs /tmp:exec,mode=1777 --cap-drop ALL \
    --security-opt no-new-privileges:true "$1" > /dev/null
  for _ in $(seq 120); do
    if log_has "is ready on port"; then return; fi
    [ "$(docker inspect --format '{{.State.Running}}' "$name")" = true ] || fail "The hub ended."
    sleep 1
  done
  fail "The hub did not start in two minutes."
}

# The hub made its own certificate, so curl cannot check it.
hello() { curl --fail --silent --show-error --insecure "https://127.0.0.1:$port/hello"; }

# The launcher must pass the stop on to the server, which then closes its database.
stop() {
  docker stop --time 20 "$name" > /dev/null
  code="$(docker inspect --format '{{.State.ExitCode}}' "$name")"
  [ "$code" != 137 ] || fail "The hub did not stop in 20 seconds."
  [ ! -s "$folder/data/hub.db-journal" ] || fail "The hub did not close its database."
  docker rm "$name" > /dev/null
}

start "$old"
before="$(hello)" || fail "The hub does not answer."
echo "The hub answers: $before"
stop
if [ -z "$new" ]; then
  echo "The image starts and stops cleanly."
  exit
fi

start "$new"
log_has "is installed" || fail "The newer server was not installed."
after="$(hello)" || fail "The hub does not answer after the update."
[ "$before" = "$after" ] || fail "The hub has another identity after the update: $after"
stop

# An older image must not take the data back to an older server.
start "$old"
hello > /dev/null || fail "The hub does not answer with the older image."
stop
echo "The image starts, updates its data and stops cleanly."
