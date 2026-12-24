# Headroom for the Mac

Headroom for the Mac lives in the menu bar. It shows how much is left of each quota and when it resets.
The app uses SwiftUI and AppKit, and shares Kotlin business logic with Android and iOS through `HeadroomKit`. See
[ARCHITECTURE.md](../docs/ARCHITECTURE.md#kotlin-multiplatform).

It needs macOS 26 or later and a Mac with Apple silicon.
It reads quotas in the same way as the phone apps: it signs in to each provider and asks the provider.
It does not run command-line tools and does not read other apps' files or cookies.

## Building

Install Xcode 27, JDK 21 and [XcodeGen](https://github.com/yonaskolb/XcodeGen) before building.
Install XcodeGen with `brew install xcodegen`.

```bash
cd macosApp
xcodegen          # writes Headroom.xcodeproj, which is not checked in
open Headroom.xcodeproj
```

The app target first runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`, which builds the Kotlin framework.
Xcode does not know your shell's `JAVA_HOME`, so `scripts/java-home.sh` finds a JDK 21.

The default build is signed for this Mac only ("Sign to Run Locally").
macOS then sees every new build as a different app, and can ask again for access to the saved sign-ins.
To avoid that, create the git-ignored file `macosApp/Local.xcconfig` with your team, and run `xcodegen` again:

```
DEVELOPMENT_TEAM = ABCDE12345
BUNDLE_ID_PREFIX = com.example
CODE_SIGN_IDENTITY = Apple Development
CODE_SIGN_STYLE = Automatic
```

## Testing

```bash
macosApp/scripts/test.sh
```

The script generates the project and runs `HeadroomTests`.
The tests use made-up accounts. They never contact a provider and never touch real sign-ins.
The Keychain tests write made-up values under a name of their own, and delete them.
One test draws every state of the panel and of the windows, in light and dark, and attaches the pictures to the test report.
A person has to look at these pictures: the test only fails when a state cannot be drawn.

```bash
macosApp/scripts/ui-test.sh
```

This script runs `HeadroomUITests`: it opens the built app with sample accounts, and clicks and types in it.
The tests take the mouse and the keyboard for about a minute, so CI does not run them.
They need developer mode, which you turn on once with `sudo DevToolsSecurity -enable`.

## How it fits together

- `App/AppModel` holds HeadroomKit's state for the views. `AppDelegate` creates the parts and joins them.
- `StatusItem/` draws the menu bar item. The user chooses what it shows: one column per account, the tightest limit, or the time until the next reset.
  Sample numbers never appear in the menu bar.
- `Panel/` is the panel under the item. `PanelController` owns the window, and `PanelPlacement` says where it goes.
  The window is fixed and clear, and larger than the card inside it. The card can then grow without moving a window on every frame.
  `PanelState` holds what the user is doing: the open rows, the selected row, and the time they look ahead to.
- `Rail/` is the timeline at the bottom of the panel. Drag along it, or press the left and right arrow keys, to see each limit at that time.
  The forecast comes from `HeadroomHorizon` in `:shared`. It assumes that you keep your average pace since the last reset.
- `Redeem/` uses an available reset. The user holds a button until it fills, because a used reset cannot come back.
  Headroom can also use a reset by itself, right before it expires. This is off until the user picks a time in Settings.
  When a limit runs out and a reset gives it back, a notification offers that reset. It leads to the button, and never uses the reset itself.
  Headroom never sends a reset by itself with less than one minute left: a late request could use the next reset instead.
  A reset for one model, as Claude has for Fable, is not offered when the whole account is out.
  `ResetUsePolicy` in `:core:model` has these rules, `HeadroomAutoResets` in `:shared` uses the reset, and `Services/ResetKeeper` runs both.
- `SignIn/` and `Windows/` hold the sign-in, Settings and licences windows. While one is open, Headroom has a Dock icon and a menu bar.
- `Services/` syncs, sends notifications, opens web pages, and starts Headroom at login.
  `SyncScheduler` syncs as often as Settings says, right after a reset, when the Mac wakes, and when the network returns.
- The project also compiles some files of the iOS app: provider logos and colours, number formats, texts, the Keychain store and the notification scheduler.
  `project.yml` lists them. Changes to those files change both apps.
- `AppIcon.icon` is the app icon, in layers. Open it with Icon Composer, which comes with Xcode.

## Links

`headroom://` links open the app: `headroom://account/<id>` shows an account in the panel, and `headroom://signin/<id>` signs one in again.
Notifications use the same links.
