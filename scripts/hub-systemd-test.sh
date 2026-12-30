#!/usr/bin/env bash
# Installs a hub as a systemd service, updates it with a newer package, and stops it.
#
#   scripts/hub-systemd-test.sh OLD_PACKAGE NEW_PACKAGE
#
# For a throwaway Linux computer, such as a GitHub runner: it changes the system, and needs sudo.
set -euo pipefail

old="$1"
new="$2"
[ "${CI:-}" = true ] || { echo "This changes the whole computer, so it runs only in CI." >&2; exit 1; }

fail() {
  echo "$1" >&2
  sudo systemctl status headroom-hub --no-pager >&2 || true
  log >&2
  exit 1
}

log() { sudo journalctl --unit headroom-hub --no-pager --output cat; }
hello() { curl --fail --silent --show-error --insecure "https://127.0.0.1:8750/hello"; }

# Waits until the hub was ready this many times since its first start.
await_ready() {
  for _ in $(seq 120); do
    if [ "$(log | grep -c "is ready on port")" -ge "$1" ]; then return; fi
    sleep 1
  done
  fail "The hub did not start in two minutes."
}

install() { sudo HEADROOM_JAVA="$JAVA_HOME/bin/java" bash "$1/install.sh"; }

install "$old"
await_ready 1
before="$(hello)" || fail "The hub does not answer."
echo "The hub answers: $before"

# The hub must not run as root, and nobody else may read its data.
[ "$(ps -o user= -p "$(systemctl show --property MainPID --value headroom-hub)" | tr -d ' ')" != root ] \
  || fail "The hub runs as root."
[ "$(sudo stat --format %a /var/lib/private/headroom-hub)" = 700 ] || fail "The data is not private."

install "$new"
await_ready 2
# Not with grep -q in a pipe: it ends at the first match, and pipefail then makes the pipe fail.
[[ "$(log)" == *"is installed"* ]] || fail "The newer server was not installed."
[ "$(hello)" = "$before" ] || fail "The hub has another identity after the update."

sudo systemctl stop headroom-hub
[ "$(systemctl show --property Result --value headroom-hub)" = success ] || fail "The hub did not stop cleanly."
sudo test ! -s /var/lib/private/headroom-hub/hub.db-journal || fail "The hub did not close its database."

# Without its key, a hub with data must not get a new one.
sudo mv /etc/headroom-hub/headroom-hub-key.cred "$HOME/key.cred"
if install "$new" 2> /dev/null; then fail "The script made a new key for old data."; fi
echo "The service starts, updates its data and stops cleanly."
