#!/usr/bin/env bash
# Generates the Xcode project and runs the macOS app's tests.
# Usage, from the repository root: macosApp/scripts/test.sh
set -euo pipefail
cd "$(dirname "$0")/.."

scripts/version.sh > /dev/null
xcodegen generate --quiet

xcodebuild \
    -project Headroom.xcodeproj \
    -scheme Headroom \
    -destination "platform=macOS,arch=arm64" \
    -derivedDataPath build \
    -collect-test-diagnostics never \
    test
