# Headroom user guide

This guide explains how to sign in, read your limits, use spare resets, and set up alerts and widgets.
To install Headroom, see the [README](../README.md#install).

- [Add an account](#add-an-account)
- [Read your limits](#read-your-limits)
- [Resets and alerts](#resets-and-alerts)
- [Widgets and quick access](#widgets-and-quick-access)
- [The Mac menu bar app](#the-mac-menu-bar-app)
- [Headroom Hub](#headroom-hub)
- [Stats and history](#stats-and-history)
- [Appearance](#appearance)
- [Google Play and APK differences](#google-play-and-apk-differences)
- [Your data](#your-data)
- [Known limitations](#known-limitations)

## Add an account

Headroom signs in to each provider with that provider's own sign-in flow. You can add several accounts of the same provider.

| Provider | How you sign in |
|---|---|
| Claude | In the browser. If the page cannot return to Headroom, copy the code it shows and paste it in the app. |
| ChatGPT Codex, Grok, JetBrains AI | In the browser. |
| GitHub Copilot, Kimi Code, Muse | With a short code that you enter on the provider's page. |
| Z.AI, OpenCode Go | With an API key. Headroom checks the key before it saves it. |

Two providers have a second, optional sign-in:

- **Z.AI** needs a ZCode sign-in to show and use spare resets.
- **Grok** can connect a Cursor account, to show Cursor usage next to the Grok limits. Some Grok accounts share one limit with Cursor. They do not need this sign-in.

### When a sign-in expires

Headroom keeps the last numbers, fades them, and shows how old they are. It sends one notification.
Select **Sign in** or **Replace API key** on the account to continue. You keep the account's history, name and alerts.

| Overview | Account | Notification |
|---|---|---|
| ![An account with an expired sign-in in the overview](screenshots/expired-sign-in-overview.png) | ![The screen of an account with an expired sign-in](screenshots/expired-sign-in-detail.png) | ![The notification about an expired sign-in](screenshots/expired-sign-in-notification.png) |

## Read your limits

Each account shows its weekly or monthly limit first, and its session limit below. In Settings, you choose if the numbers show what you **used** or what is **left**.

| What you see | What it means |
|---|---|
| A tick on the bar | Where you would be if you used the limit evenly until the reset |
| "12 pts over pace" | You used 12 percentage points more than even usage |
| A wavy bar (phones) | You are over pace, or you used at least 85% of the limit |
| "Headroom does not know this quota yet" (phones) | The provider sent a limit that Headroom does not know yet |

Open an account to see all its limits, its credits and a chart of its usage. On phones, the dotted line in the chart shows where your usage goes if you continue at the same rate.
You can zoom and move the chart, and show the current period, one month, three months or one year.

On phones, you can drag accounts into your own order, or sort them by usage or next reset. Tablets and unfolded phones show the list and the selected account side by side:

![The list of accounts next to the selected account](screenshots/expanded.png)

## Resets and alerts

### Alerts when a limit resets

Headroom can notify you when a weekly or monthly limit resets.

- **On phones,** use the bell next to each limit in the **Resets** tab. Monthly alerts are off until you turn them on. Session and daily limits never send alerts.
- **On a Mac,** use the bell inside each account. It covers all the weekly and monthly limits of that account. It also tells you when a session limit that you used up resets.

| Platform | How the alert works |
|---|---|
| Android | At the reset time, Headroom reads your usage and sends the alert after it confirms the reset. |
| iOS and macOS | The alert arrives at the time that the provider announced. Headroom does not check the reset first. |

### Spare resets

A spare reset refills a limit before its normal reset time. The provider gives it to you, and it has an expiry date.

| Provider | Headroom shows spare resets | Headroom can use them |
|---|---|---|
| ChatGPT Codex, Claude, Grok | Yes | Yes |
| Z.AI | After a ZCode sign-in | Yes. You can also ask Z.AI for new resets. |
| Other providers | No | No |

Before you use a reset, Headroom shows which limits it refills. **You cannot undo a used reset.**
Headroom also reminds you about a day before a reset expires, at most once a day. You can turn the reminders off in Settings.

On a Mac, Headroom can do two more things:

- **Offer a reset.** When a limit runs out and you have a spare reset for it, a notification offers that reset.
- **Use a reset by itself.** Headroom can use a reset 60, 30, 15 or 5 minutes before it expires. This is off until you choose a time in Settings. The Mac must be on and awake at that time.

[Usage-limit resets](RESETS.md) has the technical details for each provider.

### The reset island and Live Activity

On Android, the experimental reset island grows from the camera cutout when a limit resets while Headroom is in the background.
Turn it on in Settings, which explains the permission it needs. It never reads what is on your screen.

![The reset island, with a provider logo and a ring that refills](screenshots/reset-island-badge.png)

On iOS, turn on **Reset Live Activity** in Settings. A countdown then appears on the Lock Screen and in the Dynamic Island when a reset is less than eight hours away.

## Widgets and quick access

Android and iOS have the same widget styles. You choose the accounts that each widget shows.

| Rings | Bars | Shape | Lock screen |
|---|---|---|---|
| ![Rings widget](screenshots/widgets/widget-rings.png) | ![Bars widget](screenshots/widgets/widget-bars.png) | ![Shape widget](screenshots/widgets/widget-shape.png) | ![Lock screen widget](screenshots/widgets/widget-lock-screen.png) |

A fourth style, **Countdown**, shows the time until the next reset. On Android, Rings and Bars also show a small number when you have spare resets.

- **On Android,** add widgets from Headroom's Settings or from your home screen. You can also add a Quick Settings tile. It shows the next reset or the limit closest to running out.
- **On iOS,** add widgets from the Home Screen or Lock Screen. You can also add the Headroom control to Control Center.

## The Mac menu bar app

The menu bar item shows one column per account, your tightest limit, the next reset, or always the one account you pick. You choose which in Settings.
Click the item to open the panel. Its first line says what matters most now, such as an account that is about to run out.

![The panel with the timeline moved to Monday evening](screenshots/mac/panel-look-ahead.png)

Drag the timeline at the bottom of the panel to look ahead. Headroom shows each limit at that time, if you continue at the same pace.

| Key | What it does |
|---|---|
| Up, Down | Move between accounts |
| Return | Open an account |
| Left, Right | Move along the timeline by one hour |
| Option with Left or Right | Move from reset to reset |
| Escape | Go back to now |

If you cannot see the item, make sure that Headroom is in the `/Applications` folder. Some menu bar managers hide apps that run from another folder.

## Headroom Hub

Headroom Hub is an optional server for your own network. It keeps the sign-ins and reads your limits, and your Macs and phones show the result. You do not need it to use Headroom.
The Mac, Android and iPhone apps can connect to a hub, in a version newer than 1.7.0.

[Headroom Desk](../desk/README.md) shows your remaining quota on a round ESP32-S3 display.
Turn the knob to change accounts and press it to change quota windows. You can also swipe
sideways or vertically. For live readings, [pair the dial over USB](../desk/README.md#connect-to-headroom-hub)
at home. It can display quotas but cannot use resets or edit accounts.

On a Mac, follow these steps.

1. Set up a hub. The [hub's guide](../hub/README.md) explains how.
2. In the hub's dashboard, add a device and copy the pairing link.
3. On the Mac, open **Settings**, then **Hub**, and paste the link.
4. Select **Allow** if macOS asks about devices on your local network.

On a phone:

1. In the hub's dashboard, add a device. The page shows a QR code.
2. In Headroom on the phone, open **Settings**, then **Headroom Hub**, and scan the code.
3. Check the address and select **Connect**. The phone asks if Headroom may reach your hub. Android 17 calls this "nearby devices", and iOS calls it "your local network". Allow it.
4. Type the number that the dashboard shows.

While the phone has a hub, a sign-in on the phone adds the account to the hub, for all your devices. A device that you made read-only in the hub's dashboard cannot do this.
The phone's own accounts wait on the phone until you move them to the hub or leave it.
A red dot on the settings icon shows that you have something to do for the hub, such as moving these accounts.

You can move the accounts of your Mac or your phone to the hub. They then leave that device, and the hub is the only one that uses their sign-ins and resets.
On the phone, open **Settings**, then **Headroom Hub**, and select **Move to hub**. The button says **Move and remove** when your hub already has some of the accounts. Accounts that you do not choose are removed too: Headroom tells you which ones before it starts.
If the hub already has an account, you do not have to choose it. Headroom adds the usage history to the hub, then removes the account from the device. If the hub already has all of them, the button is **Remove from this device**, or **Remove From This Mac**.
A backup of the phone from before the move can still contain the old sign-ins. If you restore it, remove these accounts from the phone.

Your devices can also reach the hub from other networks, through Cloudflare. [Use your hub away from home](HUB-AWAY-FROM-HOME.md) explains how. Away from home, the hub's page in Headroom shows the public name, and you cannot open the dashboard.

Leave the hub before you delete Headroom from an iPhone. iOS keeps the connection, and Headroom uses it again if you install it later.

After a move, the hub and your apps ask you once to check the spare resets of these accounts. Select **Check now** and confirm the list, in the dashboard or in one of your apps. Accounts without spare resets are in one line, which you can open. Until then, the hub uses none of them by itself.

When a new version of the hub is ready, you can start the update in the hub's dashboard, on the Mac or on a phone. In the apps, it is on the page of the hub in **Settings**.

If a phone or another Mac has the same accounts without the hub, turn off automatic resets there before you turn them on in the hub. Otherwise both can use a reset.

## Stats and history

On phones, the **Stats** tab shows what you did with your limits. It works only with the history on your device. It shows:

- how many resets came before you reached the limit
- the share of your usage that each provider has
- the hours when you use the most, over 31 days
- how much was unused at each reset
- the spare resets that you used or let expire in the last year

Headroom keeps one year of history, with less detail as it gets older. To keep only the last 60 days, turn off **Keep long-term history** in Settings.

## Appearance

You can choose a light, dark or system theme. On phones, you can also choose a colour palette.

Headroom can play a shimmer when new numbers arrive and confetti when a limit resets while the app is open. You can turn off each effect.
All effects stop when you reduce motion on your device.

## Google Play and APK differences

Google Play rules require two changes in the Play version. Everything else is the same.

| Feature | Google Play version | APK from GitHub or Obtainium |
|---|---|---|
| Reset alerts | Allow "Alarms & reminders" in Android's settings to get alerts on time. Without it, they can be a few minutes late. | Alerts are on time without this step. |
| Reset island | It uses "Display over other apps". It appears below the status bar, and never on the lock screen. | It can also use an accessibility service, which has neither limit. |

Both versions have the same signing key, so you can install one over the other. The certificate has this SHA-256 fingerprint:

```
81:5F:AA:26:1D:76:B2:B3:37:E4:AB:D0:F3:BA:31:84:AD:05:FB:8E:BD:65:01:42:43:47:22:69:BC:DA:5F:C2
```

[PLAY-STORE.md](PLAY-STORE.md) explains the reasons for the differences.

## Your data

Headroom stores your sign-ins on your device: encrypted with an Android Keystore key on Android, and in the Keychain on iOS and macOS.
Accounts do not move between your phone and your Mac. Sign in on each device.
With [Headroom Hub](#headroom-hub), the sign-ins are encrypted on your own server.

An Android backup includes your accounts, settings and history, so you can move to a new phone without a new sign-in.
The sign-ins stay encrypted in the backup. The key that opens them travels separately, with end-to-end encryption.

## Known limitations

- A provider can change its service without notice. Headroom then cannot read that provider's usage until an update.
- Using a spare Grok reset is not yet tested with a real account.
- On phones, the system can stop Headroom while you sign in with the browser. If that happens, start the sign-in again.
- iOS decides when Headroom can update in the background, so widgets can show older numbers.
- Some work profiles block the accessibility service of the reset island. Use "Display over other apps" instead.
- Android lock screen widgets are not yet tested on a real device.
