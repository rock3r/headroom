#!/usr/bin/env bash
# Puts the hub's launcher, server and signed release together, for the container image.
#
#   scripts/package-hub.sh [--build NUMBER]
#
# The result is in hub/build/package. Your own keys are in hub/own-keys. The script makes
# them the first time. Keep them: a hub accepts new versions only with the keys that it knows.
#
# For an official release, HEADROOM_HUB_KEYS is a folder with root.txt, keys.txt and keys.txt.sig,
# and HEADROOM_HUB_RELEASE_KEY is the private release key.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
  echo "$1" >&2
  exit 1
}

build=()
if [ "${1:-}" = "--build" ]; then
  [[ "${2:-}" =~ ^[1-9][0-9]*$ ]] || fail "--build needs a number."
  build=("-Pheadroom.hub.build=$2")
elif [ $# -gt 0 ]; then
  fail "Use: scripts/package-hub.sh [--build NUMBER]"
fi

java=java
[ -n "${JAVA_HOME:-}" ] && java="$JAVA_HOME/bin/java"
keys_tool() { "$java" scripts/HubKeys.java "$@"; }

if [ -n "${HEADROOM_HUB_KEYS:-}" ]; then
  keys="$HEADROOM_HUB_KEYS"
  release_key="${HEADROOM_HUB_RELEASE_KEY:-}"
  [ -n "$release_key" ] || fail "HEADROOM_HUB_RELEASE_KEY is not set."
else
  keys=hub/own-keys
  if [ ! -f "$keys/keys.txt.sig" ]; then
    echo "Making your own keys in $keys"
    rm -rf "$keys"
    mkdir -p "$keys"
    keys_tool new "$keys/root.private" > "$keys/root.txt"
    public="$(keys_tool new "$keys/release.private")"
    printf 'headroom-hub-keys 1\nnumber=1\nkey=%s\n' "$public" > "$keys/keys.txt"
    keys_tool sign "$keys/keys.txt" < "$keys/root.private"
  fi
  release_key="$(cat "$keys/release.private")"
fi

# Gradle and its plugins do not need the key.
unset HEADROOM_HUB_RELEASE_KEY
./gradlew :hub:launcher:installDist :hub:server:serverArchive :hub:server:processResources \
  ${build[@]+"${build[@]}"}

# The server's own file, so the release cannot say something else.
property() { sed -n "s/^$1=//p" hub/server/build/resources/main/hub.properties; }
hash_of() { if command -v sha256sum > /dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi; }

package=hub/build/package
release="$package/release"
rm -rf "$package"
mkdir -p "$release"
cp -R hub/launcher/build/install/launcher/lib "$package/lib"
cp "$keys/root.txt" "$package/"
cp hub/server/build/hub/server.zip "$keys/keys.txt" "$keys/keys.txt.sig" "$release/"
{
  echo "headroom-hub-release 1"
  echo "version=$(property version)"
  echo "build=$(property build)"
  echo "launcher=1"
  echo "size=$(wc -c < "$release/server.zip" | tr -d ' ')"
  echo "sha256=$(hash_of "$release/server.zip" | cut -d' ' -f1)"
} > "$release/release.txt"
printf '%s' "$release_key" | keys_tool sign "$release/release.txt"

# With wrong keys, every hub would refuse this release.
keys_tool check "$(cat "$package/root.txt")" "$release/keys.txt"
trusted=
while read -r key; do
  if keys_tool check "$key" "$release/release.txt" 2> /dev/null; then trusted=1; fi
done < <(sed -n 's/^key=//p' "$release/keys.txt")
[ -n "$trusted" ] || fail "The release key is not in keys.txt."

echo "The package is in $package:"
cat "$release/release.txt"
