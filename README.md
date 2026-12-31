# Headroom

Headroom shows how much of your AI subscriptions you have left, and when each limit resets.
It runs on Android phones and tablets, on iOS, and in the menu bar of your Mac.

It works with **Claude, ChatGPT Codex, GitHub Copilot, Grok, Z.AI, Kimi Code, OpenCode Go, JetBrains AI and Muse**.

<p align="center">
  <img src="docs/screenshots/overview.png" alt="Headroom on Android: the next reset, and the usage of each account" width="200">
  &nbsp;&nbsp;
  <img src="docs/screenshots/ios/overview.png" alt="Headroom on an iPhone: the next reset, and the usage of each account" width="200">
  &nbsp;&nbsp;
  <img src="docs/screenshots/mac/panel.png" alt="Headroom on a Mac: a panel under the menu bar that says Grok is running out" width="300">
</p>

<p align="center"><b><a href="#install">Install</a> · <a href="#screenshots">Screenshots</a> · <a href="docs/USER-GUIDE.md">User guide</a> · <a href="docs/media/demo.mp4">Android demo video</a></b></p>

> [!IMPORTANT]
> Headroom is for personal use and has no affiliation with these providers.
> It reads your usage from endpoints that the providers do not document. A provider can change or block them at any time, and its terms may not allow this access.

## What you can do

- **See every limit in one place.** Session, weekly and monthly limits appear side by side for all your accounts.
- **Know if you are going too fast.** A mark on each bar shows where even usage would be. Headroom estimates when you will run out.
- **Hear when a limit resets.** You choose which resets send a notification.
- **Use your spare resets in time.** ChatGPT Codex, Claude, Grok and Z.AI sometimes give you a reset to use when you want. Headroom lists them, reminds you before they expire, and can use them for you when you ask.
- **Check without opening the app.** Use home screen and lock screen widgets on your phone, or the menu bar on your Mac.

You can try Headroom before you sign in. It shows demo data until you add an account.

## Install

| Platform | You need | Get it from |
|---|---|---|
| [Android](#android) | Android 16 or later | Google Play, GitHub or Obtainium |
| [macOS](#macos) | macOS 26 or later, on Apple silicon | Homebrew or GitHub |
| [iOS](#ios) | iOS 18 or later, and a Mac with Xcode | Source code only |
| [Headroom Desk](desk/README.md) | VIEWE UEDX46460015-MD50ET (ESP32-S3) | [Prebuilt firmware](desk/README.md#install-the-prebuilt-firmware) or source |

### Android

<a href="https://play.google.com/store/apps/details?id=dev.sebastiano.headroom"><img src="docs/media/badge_google_play.png" alt="Get it on Google Play" height="64"></a>

You can also install the APK file:

- **From GitHub:** download the `.apk` file from the [latest release](https://github.com/rock3r/headroom/releases/latest) and open it on your phone.
- **With [Obtainium](https://obtainium.imranr.dev/):** tap the badge below. Obtainium then tells you about new versions.

[<img src="docs/media/badge_obtainium.png" alt="Get it on Obtainium" width="161">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.sebastiano.headroom%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Frock3r%2Fheadroom%22%2C%22author%22%3A%22rock3r%22%2C%22name%22%3A%22Headroom%22%7D)

You can switch between Google Play and the APK at any time and keep your accounts and history.
<a id="google-play-differences"></a>Reset alerts and the reset island work [a little differently in the Google Play version](docs/USER-GUIDE.md#google-play-and-apk-differences).

### macOS

Install Headroom with [Homebrew](https://brew.sh). Use the full name, because Homebrew's own `headroom` cask is a different app:

```bash
brew install --cask rock3r/tap/headroom-quotas
```

Or install it by hand:

1. Download `headroom-mac-<version>.zip` from the [latest release](https://github.com/rock3r/headroom/releases/latest) and open it.
2. Move Headroom to the `/Applications` folder, then open it from there.

Headroom has no window at first: look for its icon in the menu bar. The app updates itself.

### iOS

Headroom is not in the App Store and has no public TestFlight yet. To use it on your iPhone, build it on a Mac:

1. Install Xcode 27, JDK 21 and [XcodeGen](https://github.com/yonaskolb/XcodeGen).
2. Clone this repository.
3. Create the file `iosApp/Local.xcconfig` with your Apple team ID and a bundle ID prefix of your own:

   ```
   DEVELOPMENT_TEAM = ABCDE12345
   BUNDLE_ID_PREFIX = com.example
   ```

4. Create the Xcode project and open it:

   ```bash
   cd iosApp && xcodegen && open Headroom.xcodeproj
   ```

5. Select your iPhone in Xcode and run the app.

[iosApp/README.md](iosApp/README.md) explains the build in more detail.

## Screenshots

All the pictures show demo data.

### On Android

| Account | Resets | Stats | Dark theme |
|---|---|---|---|
| ![One account with its limits and usage history](docs/screenshots/detail.png) | ![Upcoming resets with their alert switches](docs/screenshots/resets.png) | ![Statistics about past resets](docs/screenshots/stats.png) | ![The overview in the dark theme](docs/screenshots/overview-dark.png) |

| Bars widget | Rings widget | Shape widget |
|---|---|---|
| ![Bars widget with four accounts](docs/screenshots/widgets/widget-bars.png) | ![Rings widget with four accounts](docs/screenshots/widgets/widget-rings-grid.png) | ![Shape widget with four accounts](docs/screenshots/widgets/widget-shape.png) |

### On iOS

| Account | Resets | Stats |
|---|---|---|
| ![One account with its limits](docs/screenshots/ios/detail.png) | ![Upcoming resets with their alert switches](docs/screenshots/ios/resets.png) | ![Statistics about past resets](docs/screenshots/ios/stats.png) |

### On a Mac

| One account in detail, dark | A look ahead to Monday |
|---|---|
| ![The panel with the Claude account open](docs/screenshots/mac/panel-account-dark.png) | ![The panel with the timeline moved to Monday evening](docs/screenshots/mac/panel-look-ahead.png) |

### On Headroom Desk

| Session | Weekly quota | Reset |
|---|---|---|
| ![Claude session at 72%](docs/screenshots/desk/dial-1.png) | ![Codex weekly limit at 86%](docs/screenshots/desk/dial-2.png) | ![New quota at 100% with confetti](docs/screenshots/desk/dial-3.png) |

## Learn more

The [user guide](docs/USER-GUIDE.md) explains how to sign in, read the bars, use resets, and set up widgets and alerts. It also lists the known limitations.

To build Headroom or change the code, start here:

| Guide | What it covers |
|---|---|
| [Architecture](docs/ARCHITECTURE.md) | The modules, and how data moves between them |
| [Testing](docs/TESTING.md) and [static analysis](docs/STATIC-ANALYSIS.md) | The checks that every change must pass |
| [Conventions](docs/CONVENTIONS.md) | Code style and git workflow |
| [Headroom Hub](hub/README.md) | How to build and run your own server, which keeps the accounts for your devices |
| [iOS app](iosApp/README.md) and [Mac app](macosApp/README.md) | How to build and test each app |
| [Headroom Desk](desk/README.md) | Build the ESP32-S3 quota dial, try the demo and pair it with the Hub for live readings |
| [Releasing](docs/RELEASING.md) | How a new version reaches users |

For the Android app, install JDK 21 and Android SDK platform 37, then run `./gradlew :app:installDebug`.

## Credits and licence

Most provider logos come from [models.dev](https://models.dev) ([sst/models.dev](https://github.com/sst/models.dev), MIT licence).
The JetBrains and Cursor logos come from [Simple Icons](https://simpleicons.org) (CC0), with adaptations.
The logos remain their owners' trademarks. Headroom uses them to identify account providers.

Copyright 2026 Sebastiano Poggi. Headroom is free software under the [Apache License 2.0](LICENSE).
