#!/usr/bin/env bash
# Builds the macOS app for a release: signed with a Developer ID, notarized, zipped, and listed in a
# signed appcast.xml, which is where installed copies look for updates.
# Usage, from the repository root: macosApp/scripts/release.sh <output folder>
#
# UPDATE_PRIVATE_KEY         the private half of UPDATE_PUBLIC_KEY in project.yml
# SIGN_IDENTITY              the certificate in the keychain, by its full name:
#                            "Developer ID Application: Example Developer (TEAMID)"
# APPLE_NOTARY_API_KEY_PATH  the .p8 file of an App Store Connect API key of that team
# APPLE_NOTARY_API_KEY_ID, APPLE_NOTARY_API_ISSUER
#                            the two IDs of that key
# SKIP_NOTARIZATION=1        for a trial run. macOS does not open such a build on other Macs.
set -euo pipefail

[ $# = 1 ] || { echo "Usage: macosApp/scripts/release.sh <output folder>" >&2; exit 1; }
mkdir -p "$1"
out="$(cd "$1" && pwd)"
cd "$(dirname "$0")/.."

needed=(UPDATE_PRIVATE_KEY SIGN_IDENTITY)
[ "${SKIP_NOTARIZATION:-}" = 1 ] || needed+=(APPLE_NOTARY_API_KEY_PATH APPLE_NOTARY_API_KEY_ID APPLE_NOTARY_API_ISSUER)
for name in "${needed[@]}"; do
    [ -n "${!name:-}" ] || { echo "error: $name is not set" >&2; exit 1; }
done
# The build and its tools do not need the key.
export -n UPDATE_PRIVATE_KEY
team="$(sed -nE 's/^Developer ID Application: .*\(([A-Z0-9]{10})\)$/\1/p' <<< "$SIGN_IDENTITY")"
[ -n "$team" ] || { echo "error: SIGN_IDENTITY is not the full name of a Developer ID Application certificate" >&2; exit 1; }
if grep -q 'UPDATE_PUBLIC_KEY: ""' project.yml; then
    echo "error: UPDATE_PUBLIC_KEY in macosApp/project.yml is empty, so this build could never update itself" >&2
    exit 1
fi

version="$(scripts/version.sh)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

xcodegen generate --quiet
xcodebuild archive -quiet \
    -project Headroom.xcodeproj -scheme Headroom -configuration Release \
    -destination "generic/platform=macOS" \
    -derivedDataPath build -archivePath "$work/Headroom.xcarchive" \
    CODE_SIGN_STYLE=Manual CODE_SIGN_IDENTITY="$SIGN_IDENTITY" DEVELOPMENT_TEAM="$team"

# The export also signs the helpers inside Sparkle, which the build leaves alone.
cat > "$work/export.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>method</key><string>developer-id</string>
	<key>signingStyle</key><string>manual</string>
	<key>signingCertificate</key><string>$SIGN_IDENTITY</string>
	<key>teamID</key><string>$team</string>
</dict>
</plist>
PLIST
xcodebuild -exportArchive -quiet \
    -archivePath "$work/Headroom.xcarchive" -exportPath "$work/export" -exportOptionsPlist "$work/export.plist"
app="$work/export/Headroom.app"
codesign --verify --deep --strict "$app"

if [ "${SKIP_NOTARIZATION:-}" != 1 ]; then
    notary=(--key "$APPLE_NOTARY_API_KEY_PATH" --key-id "$APPLE_NOTARY_API_KEY_ID" --issuer "$APPLE_NOTARY_API_ISSUER")
    ditto -c -k --sequesterRsrc --keepParent "$app" "$work/notarize.zip"
    # Goes on after an error here, so that Apple's reason is printed below.
    result="$(xcrun notarytool submit "$work/notarize.zip" "${notary[@]}" --timeout 30m --wait 2>&1)" || true
    printf '%s\n' "$result"
    if ! grep -q "status: Accepted" <<< "$result"; then
        submission="$(awk '/^[[:space:]]*id:/ { print $2; exit }' <<< "$result")"
        [ -z "$submission" ] || xcrun notarytool log "$submission" "${notary[@]}" || true
        echo "error: Apple did not accept the app" >&2
        exit 1
    fi
    xcrun stapler staple "$app"
fi

# generate_appcast describes every archive in a folder, and takes the notes from the Markdown file
# with the archive's name.
name="headroom-mac-$version"
mkdir "$work/updates"
ditto -c -k --sequesterRsrc --keepParent "$app" "$work/updates/$name.zip"
# Checks the exact app that a user gets.
ditto -x -k "$work/updates/$name.zip" "$work/check"
codesign --verify --deep --strict "$work/check/Headroom.app"
if [ "${SKIP_NOTARIZATION:-}" != 1 ]; then
    xcrun stapler validate "$work/check/Headroom.app"
    spctl --assess --type execute --verbose=4 "$work/check/Headroom.app"
fi
notes="../docs/release-notes/$version.md"
[ -f "$notes" ] && cp "$notes" "$work/updates/$name.md"
printf '%s' "$UPDATE_PRIVATE_KEY" | build/SourcePackages/artifacts/sparkle/Sparkle/bin/generate_appcast \
    --ed-key-file - --embed-release-notes \
    --download-url-prefix "https://github.com/rock3r/headroom/releases/download/v$version/" \
    -o "$work/updates/appcast.xml" "$work/updates"
grep -q "sparkle:edSignature" "$work/updates/appcast.xml" || {
    echo "error: the appcast is not signed. Is UPDATE_PRIVATE_KEY the other half of UPDATE_PUBLIC_KEY?" >&2
    exit 1
}

cp "$work/updates/$name.zip" "$work/updates/appcast.xml" "$out"
(cd "$out" && shasum -a 256 "$name.zip" > "$name.zip.sha256")
ls -l "$out"
