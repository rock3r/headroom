#!/usr/bin/env bash
# Makes new keys for the hub's releases: a root key, a release key, and the list that names it.
#
#   scripts/new-hub-keys.sh PRIVATE_FOLDER PUBLIC_FOLDER
#
# The private folder gets root.private and release.private. The public folder gets root.txt,
# keys.txt and keys.txt.sig, which every hub may see. docs/RELEASING.md says where they belong.
set -euo pipefail

private="${1:?Use: scripts/new-hub-keys.sh PRIVATE_FOLDER PUBLIC_FOLDER}"
public="${2:?Use: scripts/new-hub-keys.sh PRIVATE_FOLDER PUBLIC_FOLDER}"
tool="$(cd "$(dirname "$0")" && pwd)/HubKeys.java"
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"

# Hubs that know the old root key accept nothing from a new one.
if [ -e "$public/root.txt" ] || [ -e "$private/root.private" ]; then
  echo "There are already keys. A new root key would stop the updates of every hub." >&2
  exit 1
fi
mkdir -p "$public"
(umask 077 && mkdir -p "$private")

root="$("$java" "$tool" new "$private/root.private")"
release="$("$java" "$tool" new "$private/release.private")"
printf 'headroom-hub-keys 1\nnumber=1\nkey=%s\n' "$release" > "$public/keys.txt"
"$java" "$tool" sign "$public/keys.txt" < "$private/root.private"
# Last, so a failure before it can be repeated.
printf '%s\n' "$root" > "$public/root.txt"
echo "The private keys are in $private, and the public files in $public."
