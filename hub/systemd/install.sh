#!/usr/bin/env bash
# Installs the hub as a systemd service, or updates it. Run it as root in the unpacked folder:
#
#   sudo ./install.sh
#
# It needs systemd 250 and Java 21, or newer. Set HEADROOM_JAVA if java is not in the path.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
program=/opt/headroom-hub
settings=/etc/headroom-hub
key="$settings/headroom-hub-key.cred"
unit=/etc/systemd/system/headroom-hub.service

fail() {
  echo "$1" >&2
  exit 1
}

[ "$(id -u)" = 0 ] || fail "Run this as root: sudo ./install.sh"
for file in root.txt release/server.zip headroom-hub.service lib; do
  [ -e "$here/$file" ] || fail "$file is missing. Unpack the whole archive and run install.sh there."
done

systemd="$(systemctl --version 2> /dev/null | sed -nE '1s/^systemd ([0-9]+).*/\1/p')"
[ "${systemd:-0}" -ge 250 ] || fail "The hub needs systemd 250 or newer, to encrypt its key."
command -v systemd-creds > /dev/null || fail "The program systemd-creds is missing."

java="${HEADROOM_JAVA:-$(command -v java || true)}"
[ -x "$java" ] || fail "Install Java 21 or newer first, for example openjdk-21-jre-headless."
java="$(readlink -f "$java")"
version="$("$java" -version 2>&1 | sed -nE 's/^[^"]*"([0-9]+).*/\1/p' | head -n 1)"
[ "${version:-0}" -ge 21 ] || fail "The hub needs Java 21 or newer. $java is Java ${version:-unknown}."

mkdir -p "$settings"
chmod 700 "$settings"
if [ ! -e "$key" ]; then
  # A database without its key is useless, so a new key would only hide the real problem.
  if [ -e /var/lib/private/headroom-hub/hub.db ]; then
    fail "There is a hub in /var/lib/headroom-hub, but its key $key is missing. Put it back first."
  fi
  # No PCRs: a firmware update must not lock the hub out of its own key.
  head -c 32 /dev/urandom | base64 \
    | systemd-creds encrypt --name=headroom-hub-key --tpm2-pcrs= - "$key.new"
  mv "$key.new" "$key"
  new_key=1
fi

# The old files stay until the new ones are complete.
rm -rf "$program.new"
mkdir -p "$program.new"
cp -R "$here/lib" "$here/release" "$here/root.txt" "$program.new/"
chown -R root:root "$program.new"
chmod -R u=rwX,go=rX "$program.new"

systemctl stop headroom-hub.service 2> /dev/null || true
rm -rf "$program"
mv "$program.new" "$program"
sed "s|@JAVA@|$java|" "$here/headroom-hub.service" > "$unit"
chmod 644 "$unit"
systemctl daemon-reload
systemctl reset-failed headroom-hub.service 2> /dev/null || true
systemctl enable --quiet headroom-hub.service
systemctl start headroom-hub.service

echo "Headroom Hub is installed. Its log has the link for the first setup:"
echo "  sudo journalctl -u headroom-hub -f"
if [ -n "${new_key:-}" ]; then
  echo
  echo "Save the hub's key in a safe place, such as a password manager. Without it, a backup is useless:"
  echo "  sudo systemd-creds decrypt --name=headroom-hub-key $key -"
  if ! systemd-creds has-tpm2 --quiet > /dev/null 2>&1; then
    echo
    echo "This computer has no usable TPM2. Somebody who steals its disk can read the sign-ins,"
    echo "unless the disk is encrypted."
  fi
fi
