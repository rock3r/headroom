#!/usr/bin/env bash
# Runs the macOS app's UI tests. They take the mouse and the keyboard for about a minute, and need
# developer mode: sudo DevToolsSecurity -enable
# Usage, from the repository root: macosApp/scripts/ui-test.sh
set -euo pipefail
cd "$(dirname "$0")/.."

xcodegen generate --quiet

xcodebuild \
    -project Headroom.xcodeproj \
    -scheme HeadroomUITests \
    -destination "platform=macOS,arch=arm64" \
    -derivedDataPath build \
    -resultBundlePath "${1:-build/ui-tests-$(date +%H%M%S).xcresult}" \
    test
