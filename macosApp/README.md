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

```bash
macosApp/build/Build/Products/Debug/Headroom.app/Contents/MacOS/Headroom --critique
```

Debug builds take `--critique`, for a design review by a tool that works in the background.
Headroom then shows made-up accounts, and each launch starts from the same state in a new temporary folder.
It does not read or change your accounts, your Keychain or your preferences.
It suggests a made-up name for this Mac.
It sends no requests, opens no web pages, shows no notifications, installs no updates and does not change the login items.
The panel opens at launch and stays open until you close it, and no window takes the keyboard from the app you use.
It also comes back when you close the last window.

It makes one exception for [Headroom Hub](../docs/design/HUB.md): it can pair with a hub that runs on this Mac.
A hub at any other address looks as if it were off.
To see what the Hub page says when something goes wrong, add `--hub=` and a name:

```bash
macosApp/build/Build/Products/Debug/Headroom.app/Contents/MacOS/Headroom --critique --hub=pairing-link-expired
```

Names that start with `pairing-` show why a pairing ended, and names that start with `connected-` show the state of a paired hub.
A wrong name stops the launch and prints all of them. These moments contact no hub. The answers come from `SampleHub` in `:shared`.

`LaunchMode` reads the argument, and `Surroundings` holds everything that differs.

## How it fits together

- `App/AppModel` holds HeadroomKit's state for the views. `AppDelegate` creates the parts and joins them.
- `StatusItem/` draws the menu bar item. The user chooses what it shows: one column per account, the tightest limit, the next reset, or one account that they pick.
  The last three show the logo of the account that they are about. An account that runs out before it resets gets an exclamation mark instead of a plain column.
  Sample numbers never appear in the menu bar.
- `Panel/` is the panel under the item. `PanelController` owns the window, and `PanelPlacement` says where it goes.
  The window is fixed and clear, and larger than the card inside it. The card can then grow without moving a window on every frame.
  `PanelState` holds what the user is doing: the open row, the control with the focus, and the time they look ahead to.
  One row is open at a time. Up and Down move between the rows, Tab goes to the next control, and Return opens a row.
  The bell in an open row turns the reset notification of that account on or off. It is off for as long as macOS does not allow notifications.
- `Rail/` is the timeline at the bottom of the panel. Drag along it, or press Left and Right, to see each limit at that time.
  The arrow keys move by whole hours. With Option they move from reset to reset. Escape goes back to now.
  The forecast comes from `HeadroomHorizon` in `:shared`. It assumes that you keep your average pace since the last reset.
- `Redeem/` uses a spare reset, which is a reset that the provider gives the user to use when they want. The user holds a button until it fills, because a used reset cannot come back.
  Headroom can also use a reset by itself, right before it expires. This is off until the user picks a time in Settings.
  When a limit runs out and a reset gives it back, a notification offers that reset. It leads to the button, and never uses the reset itself.
  Headroom never sends a reset by itself with less than one minute left: a late request could use the next reset instead.
  A reset for one model, as Claude has for Fable, is not offered when the whole account is out.
  `ResetUsePolicy` in `:core:model` has these rules, `HeadroomAutoResets` in `:shared` uses the reset, and `Services/ResetKeeper` runs both.
- `SignIn/` and `Windows/` hold the sign-in, Settings and licences windows. While one is open, Headroom has a Dock icon and a menu bar.
  Cursor is in the list of providers too, but it has its own sign-in in `App/AppModel+Cursor`.
- `Support/Ink` has the colours for text and marks. The accent colour of the Mac can be too light to read, so text uses a darker or lighter shade of it.
- `Support/Motion` has every animation. Headroom follows the Reduce Motion setting of macOS and has no switch of its own.
  Debug builds take `--reduce-motion`, to see that without a change to the whole Mac.
- `Services/` syncs, sends notifications, opens web pages, and starts Headroom at login.
  `SyncScheduler` syncs as often as Settings says, right after a reset, when the Mac wakes, and when the network returns.
  `Updates` looks for new versions of Headroom, and `SparkleUpdater` does the work with Sparkle. When Headroom finds a version by itself, the panel shows an Update button.
  Debug builds never update themselves, and neither does a build without `UPDATE_PUBLIC_KEY`. See [RELEASING.md](../docs/RELEASING.md#macos).
  `WebCache` keeps web responses off the disk. When the disk is almost full, macOS quits apps to clear their cache folders, and nothing would open Headroom again.
- The project also compiles some files of the iOS app: provider logos and colours, number formats, texts, the Keychain store and the notification scheduler.
  `project.yml` lists them. Changes to those files change both apps.
- `AppIcon.icon` is the app icon, in layers. Open it with Icon Composer, which comes with Xcode.

## Links

`headroom://` links open the app: `headroom://account/<id>` shows an account in the panel, and `headroom://signin/<id>` signs one in again.
Notifications use the same links.
A pairing link of a hub (`headroom://hub?…`) opens the Hub page, which asks before it contacts anything.
