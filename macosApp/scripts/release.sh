#!/usr/bin/env bash
# Builds the macOS app for a release: signed with a Developer ID, notarized, zipped, and listed in a
# signed appcast.xml, which is where installed copies look for updates.
# Usage, from the repository root: macosApp/scripts/release.sh <output folder>
#
# UPDATE_PRIVATE_KEY   the private half of UPDATE_PUBLIC_KEY in project.yml
# DEVELOPER_ID_TEAM    the team of the "Developer ID Application" certificate in the keychain
# NOTARY_KEY, NOTARY_KEY_ID, NOTARY_ISSUER_ID
#                      an App Store Connect API key: the path of its .p8 file, and its two IDs
# SKIP_NOTARIZATION=1  for a trial run. macOS does not open such a build on other Macs.
set -euo pipefail

[ $# = 1 ] || { echo "Usage: macosApp/scripts/release.sh <output folder>" >&2; exit 1; }
mkdir -p "$1"
out="$(cd "$1" && pwd)"
cd "$(dirname "$0")/.."

needed=(UPDATE_PRIVATE_KEY DEVELOPER_ID_TEAM)
[ "${SKIP_NOTARIZATION:-}" = 1 ] || needed+=(NOTARY_KEY NOTARY_KEY_ID NOTARY_ISSUER_ID)
for name in "${needed[@]}"; do
    [ -n "${!name:-}" ] || { echo "error: $name is not set" >&2; exit 1; }
done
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
    CODE_SIGN_STYLE=Manual CODE_SIGN_IDENTITY="Developer ID Application" DEVELOPMENT_TEAM="$DEVELOPER_ID_TEAM"

# The export also signs the helpers inside Sparkle, which the build leaves alone.
cat > "$work/export.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>method</key><string>developer-id</string>
	<key>signingStyle</key><string>manual</string>
	<key>signingCertificate</key><string>Developer ID Application</string>
	<key>teamID</key><string>$DEVELOPER_ID_TEAM</string>
</dict>
</plist>
PLIST
xcodebuild -exportArchive -quiet \
    -archivePath "$work/Headroom.xcarchive" -exportPath "$work/export" -exportOptionsPlist "$work/export.plist"
app="$work/export/Headroom.app"
codesign --verify --deep --strict "$app"

if [ "${SKIP_NOTARIZATION:-}" != 1 ]; then
    ditto -c -k --keepParent "$app" "$work/notarize.zip"
    xcrun notarytool submit "$work/notarize.zip" --wait \
        --key "$NOTARY_KEY" --key-id "$NOTARY_KEY_ID" --issuer "$NOTARY_ISSUER_ID"
    xcrun stapler staple "$app"
    spctl --assess --type execute "$app"
fi

# generate_appcast describes every archive in a folder, and takes the notes from the Markdown file
# with the archive's name.
name="headroom-mac-$version"
mkdir "$work/updates"
ditto -c -k --sequesterRsrc --keepParent "$app" "$work/updates/$name.zip"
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
