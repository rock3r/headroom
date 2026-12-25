# Releasing

Pushing a version tag, such as `v1.0.0`, starts the [Release workflow](../.github/workflows/release.yml).
The workflow builds a minified APK and a Play bundle. It signs both with the release key and checks their signatures.
An emulator then runs a smoke test on the APK. A failed smoke test stops publication.
The same workflow first builds, signs and notarizes the macOS app. See [macOS](#macos).
After success, the workflow attaches both apps and their SHA-256 checksums to the GitHub release, then uploads the bundle to Google Play.
The same tag also starts the [iOS release workflow](../.github/workflows/ios-release.yml), which uploads an iOS build to TestFlight.
See [iOS and TestFlight](#ios-and-testflight).

## Steps

1. Set `versionName` in `app/build.gradle.kts` and increase `versionCode` by one.
   Set the same version as `MARKETING_VERSION` in `iosApp/project.yml`.
   In `macosApp/project.yml`, set `MARKETING_VERSION` to `versionName` and `CURRENT_PROJECT_VERSION` to `versionCode`.
   `macosApp/scripts/version.sh` checks that the macOS app and the Android app match, and CI runs it.
   Each workflow stops if the tag does not match its version.
2. Write `docs/release-notes/<version>.md`. If the file is missing, GitHub generates notes from commits.
3. Write plain-text Play notes in `app/src/main/play/release-notes/en-US/default.txt`, using at most 500 characters.
   The workflow rejects longer notes before building. Unchanged notes cause Play to display the previous release's text.
4. Update the Claude Code version that Headroom sends to Claude:

   ```bash
   scripts/update-claude-code-version.sh
   ```

   The script reads the latest published Claude Code version with `npm view @anthropic-ai/claude-code version`.
   It updates `ClaudeCodeIdentity.VERSION` in `:core:quota` and prints the change.
   Claude lists usage-limit resets only for recent Claude Code clients. An old client version hides Claude resets from Headroom.
   [RESETS.md](RESETS.md#claude) describes this requirement.
5. Run `./gradlew check`, commit, and push `main`.
6. Tag the commit and push the tag:

   ```bash
   git tag -a v1.0.0 -m "Headroom 1.0.0"
   git push origin v1.0.0
   ```

7. Wait for completion, then check the GitHub release and Play Console.
   For failures, follow [The smoke test](#the-smoke-test).
8. Update the Homebrew cask, `Casks/headroom-quotas.rb` in [rock3r/homebrew-tap](https://github.com/rock3r/homebrew-tap).
   Set `version`, and set `sha256` to the value in `headroom-mac-<version>.zip.sha256` from the GitHub release.

## Google Play

`./gradlew :app:bundlePlay` builds the separate `play` build type with Play policy changes.
The workflow uploads it through Gradle Play Publisher to the track named by `PLAY_TRACK`.
An unset variable selects production. Play upload runs after GitHub publication, so upload failures leave the GitHub release available.
Fix the cause and rerun the failed job.
[PLAY-STORE.md](PLAY-STORE.md) covers build differences, listing files and Console settings.

## iOS and TestFlight

The iOS workflow runs on macOS. It generates the Xcode project, archives the Release build and uploads it to App Store Connect.
The workflow waits for processing. The internal TestFlight group, `Internal`, has access to all builds, so its testers get the build without further steps.
It never submits a build for App Review. Run the workflow by hand from the Actions tab to upload a build without a tag.

The workflow asks App Store Connect for the next build number of the version, so nobody edits `CURRENT_PROJECT_VERSION`.
Signing is automatic and cloud-managed: xcodebuild signs with the App Store Connect API key, and no certificate or profile is stored.

| What | Where |
|---|---|
| Apple team | `Q7CUB3RNAK`, the default `DEVELOPMENT_TEAM` in `iosApp/Signing.xcconfig` |
| Bundle IDs and App Group | `dev.sebastiano.headroom`, `dev.sebastiano.headroom.widgets`, `group.dev.sebastiano.headroom` |
| App Store Connect app | "Headroom: AI Quota Tracker", app ID in the `ASC_APP_ID` repository variable |
| API key (Admin role) | GitHub Actions secrets `ASC_KEY_ID`, `ASC_ISSUER_ID` and `ASC_PRIVATE_KEY`, the contents of the `.p8` file |

To upload from a Mac by hand, archive with `-allowProvisioningUpdates` and upload with the [`asc`](https://github.com/rudrankriyam/App-Store-Connect-CLI) CLI:

```bash
cd iosApp && xcodegen && cd ..
asc xcode archive --project iosApp/Headroom.xcodeproj --scheme Headroom --configuration Release \
    --archive-path build/Headroom.xcarchive --xcodebuild-flag=-allowProvisioningUpdates \
    --xcodebuild-flag=-destination --xcodebuild-flag=generic/platform=iOS \
    --xcodebuild-flag=CURRENT_PROJECT_VERSION=<next build number>
asc xcode export --archive-path build/Headroom.xcarchive --ipa-path build/Headroom.ipa \
    --xcodebuild-flag=-allowProvisioningUpdates
asc publish testflight --app <app ID> --ipa build/Headroom.ipa --upload-only --wait
```

## macOS

The macOS app ships in the GitHub release as `headroom-mac-<version>.zip`. It is not in the Mac App Store.
Installed copies update themselves with [Sparkle](https://sparkle-project.org).
They read `appcast.xml`, the list of versions, from the newest GitHub release.

`macosApp/scripts/release.sh` builds the app, signs it with a Developer ID, sends it to Apple for notarization, and writes the zip and `appcast.xml`.
The release job waits for this step. A GitHub release without `appcast.xml` would stop updates for every Mac.
So a macOS failure also stops the Android release.
A release that you create by hand must have `appcast.xml` too, or must not be marked as the latest release.

The app must be installed in `/Applications`. Vanilla, a menu bar manager, hides the icon of a copy that runs from another folder, such as a build folder.
Check a release from `/Applications` too.

Sparkle compares `CURRENT_PROJECT_VERSION`, not the version name. A release with the same number is not an update.

### Check signing before a tag

Run the [Notarize macOS app](../.github/workflows/notarize-macos.yml) workflow from the Actions tab.
It runs the same steps as a release and publishes nothing. Download the app from the workflow run.
GitHub shows this workflow only after it is on `main`.

Both workflows build only commits that are in the history of `main`. A tag on another branch fails.

### Secrets

GitHub does not show the value of a secret. The values are in 1Password.

| Secret | Contents |
|---|---|
| `APPLE_DEVELOPER_ID_P12` | The Developer ID Application certificate and its key: the `.p12` file as base64 |
| `APPLE_DEVELOPER_ID_P12_PASSWORD` | The password of the `.p12` file |
| `APPLE_SIGNING_KEYCHAIN_PASSWORD` | The password of the temporary keychain: a long random value |
| `APPLE_DEVELOPER_IDENTITY` | The full name of the certificate, such as `Developer ID Application: Example Developer (TEAMID)` |
| `APPLE_NOTARY_API_KEY` | An App Store Connect API key of the same team: the `.p8` file as base64 |
| `APPLE_NOTARY_API_KEY_ID` | The ID of that key |
| `APPLE_NOTARY_API_ISSUER` | The issuer ID of that key |
| `HEADROOM_UPDATE_PRIVATE_KEY` | The private key for updates, from the 1Password item "Headroom Sparkle update key" |

Pull requests never get these secrets.

Use the same Apple team for every release. macOS ties the saved sign-ins to the team that signed the app.

Never replace the key for updates. Installed copies accept only updates that are signed with it.
Its public half is `UPDATE_PUBLIC_KEY` in `macosApp/project.yml`.

### Build a release on a Mac

The Developer ID certificate must be in the login keychain.
Set `SKIP_NOTARIZATION=1` to try the script without Apple's check:

```bash
SKIP_NOTARIZATION=1 \
SIGN_IDENTITY="Developer ID Application: Example Developer (TEAMID)" \
UPDATE_PRIVATE_KEY="$(op read 'op://Private/Headroom Sparkle update key/password')" \
    macosApp/scripts/release.sh build/mac-release
```

For a notarized app, leave out `SKIP_NOTARIZATION`.
Set `APPLE_NOTARY_API_KEY_PATH` to the `.p8` file, and set `APPLE_NOTARY_API_KEY_ID` and `APPLE_NOTARY_API_ISSUER`.

## The smoke test

The workflow tests the exact release APK on an API 37 emulator before publication.
R8 minifies release builds, while end-to-end tests use debug builds. Only running the minified APK can expose R8-specific failures.

[`scripts/release-smoke-test.sh`](../scripts/release-smoke-test.sh) installs the APK and controls it through adb and UI Automator.
The script needs no test APK or extra R8 keep rules. A fresh install starts demo mode without real accounts or tokens.
The script checks these steps in order:

1. The overview shows the demo accounts.
2. Refresh changes Claude's weekly usage.
3. Claude's detail opens, and Back returns to the overview.
4. The Resets tab, the Stats tab and Settings open.

The script fails on an app crash or a screen that takes more than 20 seconds to appear.
The release job reuses the emulator cache saved by the end-to-end CI job on `main`.

After a failure, download the workflow's `release-smoke-test` artifact.
It contains step screenshots, the failure screenshot and window hierarchy, logcat output and the emulator log.
Fix the cause on `main`, then move and push the tag:

```bash
git tag -fa v1.0.0 -m "Headroom 1.0.0"
git push --force origin v1.0.0
```

For a local emulator, build a release APK, sign it with any key, and pass it to the script.
The script uninstalls Headroom first. Do not use a phone that holds real Headroom accounts.

```bash
./gradlew :app:assembleRelease
apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android \
    --out app-release-smoke.apk app/build/outputs/apk/release/app-release-unsigned.apk
ANDROID_SERIAL=emulator-5554 scripts/release-smoke-test.sh app-release-smoke.apk
```

The smoke test uses no sign-in and reads no real provider responses.
JVM tests check response parsing with recorded fixtures before R8 runs.

## Obtainium

Users can install and update Headroom through [Obtainium](https://obtainium.imranr.dev/) using GitHub releases.
Preserve these release rules so Obtainium can find updates:

- Attach one `.apk` per release. Multiple APKs require users to choose an asset.
  Per-ABI builds require an APK filter in the README link.
- Match the version tag to the installed `versionName`. The tag can include a leading `v`, as in `v1.2.0`.
  Obtainium compares these version numbers.

## The release key

Sign every release with the same key. Android rejects updates signed with a different key.
Losing the key forces users to uninstall Headroom before installing a new release. Uninstalling deletes their accounts.

| What | Where |
|---|---|
| The keystore (PKCS12) and its password | 1Password, vault **Private**, item **Headroom Android release key** |
| The key alias | `headroom` |
| The certificate's SHA-256 | `81:5F:AA:26:1D:76:B2:B3:37:E4:AB:D0:F3:BA:31:84:AD:05:FB:8E:BD:65:01:42:43:47:22:69:BC:DA:5F:C2` |
| The copy that CI uses | GitHub Actions secrets `HEADROOM_KEYSTORE_BASE64`, `HEADROOM_KEYSTORE_PASSWORD`, `HEADROOM_KEY_ALIAS` and `HEADROOM_KEY_PASSWORD` |
| Play App Signing | The same key, uploaded to the Play Console with PEPK, so Play and GitHub installs update each other |

The keystore and key use the same password.
The workflow rejects APKs whose signing certificate differs from the fingerprint above.

For a local signed build, export the keystore from 1Password and run:

```bash
HEADROOM_KEYSTORE_FILE=/path/to/headroom-release.p12 \
HEADROOM_KEYSTORE_PASSWORD=... HEADROOM_KEY_ALIAS=headroom HEADROOM_KEY_PASSWORD=... \
./gradlew :app:assembleRelease
```

Without these variables, Gradle leaves the release unsigned.
Debug builds use the debug key. Debug and release installs cannot update each other.
