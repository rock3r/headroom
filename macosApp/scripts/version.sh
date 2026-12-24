#!/usr/bin/env bash
# Prints the version of the macOS app, and fails when it is not the version of the Android app.
# Usage, from the repository root: macosApp/scripts/version.sh
set -euo pipefail
cd "$(dirname "$0")/../.."

setting() { sed -nE "s/^[[:space:]]*$1: \"([^\"]+)\"/\1/p" macosApp/project.yml; }
mac="$(setting MARKETING_VERSION) ($(setting CURRENT_PROJECT_VERSION))"
android="$(sed -nE 's/^[[:space:]]*versionName = "([^"]+)"/\1/p' app/build.gradle.kts) ($(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+)/\1/p' app/build.gradle.kts))"
if [ "$mac" != "$android" ]; then
    echo "error: macosApp/project.yml has version $mac, but app/build.gradle.kts has $android" >&2
    exit 1
fi
setting MARKETING_VERSION
