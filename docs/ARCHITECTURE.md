# Architecture

## Modules

| Module | Kind | Contents |
|---|---|---|
| `:core:model` | Kotlin Multiplatform (JVM, iOS, macOS) | Quota types, pace maths, reset alert policy, countdown formatting, repository contracts, demo data |
| `:core:quota` | Kotlin Multiplatform (JVM, iOS, macOS) | One fetcher per provider: calls the provider's usage endpoint and parses it into the model |
| `:core:auth` | Kotlin Multiplatform (JVM, iOS, macOS) | OAuth (PKCE, loopback redirect, device code), API keys, token refresh, token store contract |
| `:core:storage` | Kotlin Multiplatform (Android, JVM, iOS, macOS) | Room database (accounts, snapshots, history, reset events), DataStore settings, account fetching and sign-in bookkeeping |
| `:core:data` | Android library | Encrypted token store, sync worker, reset alarms, notifications, the Android wiring (`DataGraph`) |
| `:shared` | Kotlin Multiplatform (JVM, iOS, macOS) | The `HeadroomKit` framework for the iOS and macOS apps: wiring, Keychain-backed token store, Swift-friendly view models |
| `:hub:protocol` | Kotlin Multiplatform (JVM, iOS, macOS) | Messages, the pairing link and version rules that the apps and [Headroom Hub](design/HUB.md) share. It uses no other module |
| `:hub:accounts` | Kotlin Multiplatform (JVM, iOS, macOS) | Turns what a hub sends into the types of `:core:model`, so that the screens do not need to know about hubs. `HubAccounts` is a repository of the hub's accounts, `HubResets` uses their resets through the hub, and `HubOrOwnSettings` has the settings that belong to the hub. `:shared` uses it for the Mac app: while there is a hub, `Sources` gives the hub's accounts in place of the app's own ones. `:core:data` uses it for the Android app, with `HubOrOwnAccounts` and `HubOrOwnResets`. `HubMoves` gives the accounts of either app to the hub, and `ProviderGate` stops all calls to the providers during that time |
| `:hub:client` | Kotlin Multiplatform (JVM, iOS, macOS) | How an app pairs with a hub, checks it, follows its live state, changes its accounts, updates it and leaves it. It accepts only the certificate from the pairing link. An app that nobody looks at can close the connection (`follows`) and read the state once (`catchUp`) |
| `:hub:launcher` | JVM, no libraries except Kotlin's own | Starts and updates the [Headroom Hub](design/HUB.md) server: it checks the signature of a release, copies the database, tries the new version, and goes back to the old one when it does not work. `:hub:server:serverArchive` makes the archive that it starts. `scripts/package-hub.sh` puts both in one package |
| `:hub:server` | JVM | The [Headroom Hub](design/HUB.md) server: HTTPS with its own certificate, encrypted secrets, one Room database, a scheduler that syncs the accounts, a dashboard that signs in to providers, a stream that sends the accounts and their quotas to the paired apps, and an API that lets these apps sign in to providers for the hub. It uses `:core:auth`, `:core:quota` and `:core:storage`. Its database has the apps' account tables, with its own migrations. Its first release is still to come |
| [desk/](../desk/README.md) | C++17, ESP32-S3 and host tests | Standalone read-only Hub client built with PlatformIO outside Gradle. A Wi-Fi task reads server-sent events and queues the latest quota snapshot for the display task. |
| `:core:designsystem` | Android library, Compose | Theme, quota indicators, provider avatars, shapes and motion specs |
| `:third-party:compose-charts` | Android library, Compose (vendored) | Declarative Compose charts (`charts-core` and `charts-compose` from `c5inco/compose-charts`) for the account detail usage history chart |
| `:widget` | Android library | Remote Compose widgets for the home screen and the lock screen |
| `:app` | Android application | Screens, navigation, adaptive layouts, dependency wiring |

`:app` depends on `:widget`, `:core:designsystem`, `:third-party:compose-charts` and `:core:data`.
`:core:data` depends on `:core:storage`, which depends on `:core:quota` and `:core:auth`.
Those modules depend on `:core:model`.
`:widget` uses `:core:designsystem` to share the app's colour palettes.
The JVM modules have no Android dependencies. Their tests run directly on the JVM.

### Kotlin Multiplatform

Kotlin Multiplatform shares business logic with the SwiftUI apps for iOS and macOS.
The `headroom.kmp.library` convention creates JVM, `iosArm64`, `iosSimulatorArm64` and `macosArm64` targets.
Shared source belongs in `src/commonMain`; shared tests belong in `src/commonTest`. Android modules use the JVM target.
Common code uses `kotlin.time`, `kotlinx-datetime`, `kotlinx-atomicfu` locks and Okio hashing.
It avoids `java.time` and `synchronized`.
`KtorQuotaHttpClient` uses Ktor's OkHttp engine on JVM and Android, and Darwin engine on iOS and macOS.
`:core:model`, `:core:quota`, `:core:auth` and `:core:storage` use Kotlin Multiplatform.

`:core:storage` uses `headroom.kmp.android.library` to add an Android target for Room and DataStore's separate Android builds.
Android keeps its system SQLite and existing paths: `headroom.db` and `files/datastore/settings.preferences_pb`.
iOS and macOS use Room's bundled SQLite. The JVM target uses bundled SQLite only to run `commonTest` on the host.
`HeadroomStorage` is the public entry point. Each platform supplies `openHeadroomStorage`.
The shared sign-in state machine also lives in `:core:storage`, in `RealSignInController` and `AuthSignInSteps`.
With a hub, `HubSignIn` and `HubServiceSignIn` in `:hub:accounts` do these sign-ins on the hub. They implement the same interfaces, `SignInController` and `LinkedSignIn`. `HubOrOwnSignIn` and `HubOrOwnLinkedSignIn` choose between the two.

`:shared` builds the static `HeadroomKit` framework for iOS and macOS.
`openHeadroom(directory:secrets:)` connects storage, sync and sign-in, matching Android's `DataGraph` and `AppGraph`.
The app implements `SecureValueStore` with the Keychain.
`SecureTokenStore` uses the Android token store's compare-and-swap revision rules.
Swift observes `OverviewUi` and `SignInUi` through main-thread callbacks.
They carry plain values and stable identifiers (`"network"`, `"over"`). The apps supply the display text.

The SwiftUI app lives in `iosApp/`. Its [README](../iosApp/README.md) describes builds, tests and integration.
XcodeGen creates the Xcode project from `iosApp/project.yml`.

The menu bar app for the Mac lives in `macosApp/`. Its [README](../macosApp/README.md) describes the same.
It compiles some files of the iOS app by path, such as the provider logos, the Keychain store and the notification scheduler.
On the Mac, `SignInVault` keeps all sign-ins in one Keychain item, because macOS can ask the user about each item.
`HeadroomHorizon` in `:shared` gives it a headline ("Grok is running out") and a forecast of every limit at a later time.
The rules are in `Outlook.kt` and `Forecast.kt` in `:core:model`. Only the Mac app uses them so far.

`LoopbackServer` handles OAuth HTTP redirects in common code through a small socket interface.
It uses JVM `ServerSocket` or POSIX sockets on iOS and macOS, bound only to the loopback address.
iOS sign-in pages must open in `ASWebAuthenticationSession`.
Safari backgrounds Headroom, which lets iOS suspend the app and stop the listener from answering.
macOS does not suspend Headroom, so sign-in there opens the default browser.

## Data flow

All refresh triggers use the same sync path. Sync writes snapshots to Room.
The app, widgets and reset scheduler read those snapshots without making their own network requests.

1. A WorkManager job, app start, pull-to-refresh action or widget tap requests a refresh for one or all accounts.
2. Sync gets an access token from the token store and refreshes it if needed. It then calls the provider's fetcher.
3. Sync saves the latest snapshot and one history point per window, including when the window resets.
   When long-term history is on (`HistoryRetention.LongTerm`, the default), sync keeps a year of history:
   every point for 7 days, then one per 1-hour bucket up to 31 days, per 3-hour bucket up to 92 days, and
   per 12-hour bucket up to 365 days, always keeping each reset period's first and peak points.
   Compaction runs at most once an hour for the synced account and scans only points older than 7 days.
   When long-term history is off (`HistoryRetention.ShortTerm`), sync keeps 60 days at full resolution and
   deletes older points on the next sync.
4. The UI and widgets observe the repository through a `Flow`.
5. The reset scheduler sets an alarm for each weekly window, 10 seconds after `resets_at`.
   The alarm fetches the account again. It posts an alert after usage drops or `resets_at` advances by about a week.

## Quota windows

A `QuotaSnapshot` contains `QuotaWindow` entries. Each entry has a `WindowKind`.
The kind controls alerts, pace calculations and the account's primary window.

| Kind | Meaning | Resets | Alerts |
|---|---|---|---|
| `Session`, `Daily` | Short windows, such as the 5-hour session | Yes | Never |
| `Weekly` | Weekly limits | Yes | On by default |
| `Monthly` | Monthly limits | Yes | Opt-in |
| `Other` | A window of unknown length | Maybe | Never |
| `Credit` | A one-time amount, such as a promotional credit | No, it expires | Never |

A credit uses `expiresAt` and has no `resetsAt`. Account details display "Expires <date>".
For monetary quotas, `usedAmount` and `limitAmount` hold amounts. `amountUnit` holds a currency code such as `USD`.

A provider window unknown to Headroom has `isRecognised = false`.
The fetcher preserves it and derives a label from its key. New quotas can therefore appear without an app update.
Account details add an info button with an explanatory tooltip beside the label.

Credits and unrecognised windows have `QuotaWindow.isInformational` set.
`ResetPolicy.canAlert` excludes them from alerts. `NextReset` excludes them from next-reset selection.
`Pace` gives them no pace or attention state. `AccountState` excludes them from primary and session window selection.
Widgets show only primary windows, session windows and the next reset, so they omit informational windows.

### Claude usage

`ClaudeQuotaFetcher` reads `GET /api/oauth/usage` and maps its keys to windows:

- Known keys, including `five_hour`, `seven_day` and `seven_day_*`, produce reset windows.
- `iguana_necktie` identifies the Claude Code cloud session credit. `cinder_cove` identifies the Claude Code and Cowork credit.
  Headroom treats their `resets_at` values as expiry dates.
- Unknown objects with non-null `limit_dollars` become credits labelled "Credit · <name>".
  Other unknown objects become `Other` windows.
- Each `weekly_scoped` row in `limits` becomes a "Weekly · <name>" window, named from `scope.model` or `scope.surface`.
  The fetcher classifies rows by `kind`. It omits rows whose model already appears in a flat `seven_day_<name>` key.

### Muse usage

`MuseQuotaFetcher` reads limits from `POST /muse-code/key` on `api.meta.ai`, matching the Muse CLI's startup request.
`MuseDeviceAuth` in `:core:auth` implements the CLI's device-code sign-in.
Meta issues a device client access (DCA) token without a refresh token. Headroom stores the DCA token as the credential.
The credential expires only if Meta's response specifies an expiry time.

`subs_usage.window` becomes a session window, usually five hours. `subs_usage.weekly` becomes a weekly window.
An account without an active subscription returns no `subs_usage`. Headroom reports `QuotaErrorKind.Access` for that response.
Meta supplies no stored usage-limit resets for Muse Code, so Muse has no reset client.
Normal reset alerts use the quota windows' reset times.

## Expired sign-in

A sync failure with `QuotaErrorKind.Auth` sets `AccountState.isSignInExpired`.
`QuotaResult.Failure` and `AccountState` also carry an optional `AuthFailureReason`, such as `KeyExpired` when a provider reports that an API key itself has expired (for example OpenCode Go's `error.code == "api_key_expired"` on HTTP 401).
`RoomQuotaRepository` stores that reason alongside `Auth` in `lastError` (`"Auth:KeyExpired"`) and retains the stale snapshot and Auth error through later failures, including network errors.
Only a successful sync clears the Auth error.

- `Modifier.stale` and `StaleStyle` in `:core:designsystem` fade usage values towards grey.
  Stale indicators stay flat. Pace uses the last successful sync time.
  `Age` rounds labels such as "Last updated 2 hours ago" to the nearest unit.
- Cards and account details keep the action fully visible.
  OAuth and device-code providers show "Sign-in expired" and a "Sign in" action.
  API-key providers (`Provider.usesApiKey`) show "API key expired" (when `authReason` is `KeyExpired`, with instructions to create a new key in the provider's console) or "API key rejected", and a "Replace API key" action.
  Bars, single-ring and single-shape widgets show a fully visible "Sign in" label.
  Ring grids, lock screen widgets and Shape grids replace the number with a red "!" badge.
  Rings retain the account name below them. Content descriptions announce the expiry and the last usage values.
  Tapping a stale widget account opens sign-in.
- Expired accounts cannot supply the next reset, receive reset alarms or appear under upcoming resets.
- After every refresh, `SignInAlertingRepository` in `:core:data` runs `SignInAlertPolicy`.
  The first expiry posts a warning on "Sign-in problems", worded for either an expired sign-in or an expired/rejected API key, and re-posts it if the account's `authReason` changes while expired.
  A successful sync or account removal clears the warning. Tapping the warning or receiving a network error leaves it in place.
- "Sign in" / "Replace API key" starts the provider's normal flow (`SignInState.Starting` for OAuth and device code, `SignInState.ApiKey` for API keys).
  `SignInManager.reauthenticate` saves new tokens under the same account ID, preserving history, name and alert switches.
  It updates the label if the provider returns a new email.
  It rejects a different provider account ID when both credentials have one; otherwise it compares email addresses.
  Copilot and API-key providers supply no account identity, so Headroom accepts any sign-in for them.
- For API-key providers, `SignInManager` validates a submitted key with one quota fetch before saving it, then stores that snapshot on the account (`AccountsRepository.storeSnapshot`) instead of fetching a second time.
  When the provider rejects the key with `QuotaErrorKind.Auth`, `SignInManager` throws `InvalidApiKeyException`, leaving any stored credential untouched, and `RealSignInController` returns to `SignInState.ApiKey` with an inline error (`ApiKeyRejection.Expired` or `ApiKeyRejection.Unauthorized`).
  When validation fails with a network error, nothing is saved and the flow moves to `SignInState.Failed(SignInError.Network)` so the user can retry.
- Debug builds preview it with demo data:
  `adb shell am broadcast -n dev.sebastiano.headroom/.DemoSignInExpiredReceiver`
  (add `--ez clear true` to undo).

## Usage-limit resets

Sync reads Codex, Grok, Claude and Z.AI resets alongside usage. Room saves them with the snapshot.
Users can redeem Codex, Grok, Claude and Z.AI resets and request more Z.AI cards.
Z.AI requires a separate ZCode sign-in. `:core:auth` stores that credential alongside the account's API key.
Headroom reminds users about usable resets about a day before expiry.
Sync records used and expired resets for Stats.
Reset clients live in `:core:quota`, storage in `:core:storage`, sync and reminder scheduling in `:core:data`, and screens in `:app`.
[RESETS.md](RESETS.md) describes redemption, history and logging.

## Demo mode

`FakeQuotaRepository` in `:core:model` supplies demo accounts when no account has signed in.
`DemoUsage` generates hourly demo history across the retention horizon (a year when long-term history is on,
60 days when off) and compacts it with `HistoryRetention`.
UI tests, end-to-end tests and README screenshots use the same repository.

## Device migration and Restore Credentials

On Android, `allowBackup="true"` and `fullBackupOnly="true"` back up app configuration (`headroom.db`, DataStore preferences for settings, alerts and widgets) and the encrypted credential preferences (`credentials.xml`), while `res/xml/data_extraction_rules.xml` excludes the device-local Android Keystore-wrapped keyset (`credentials_keyset_prefs.xml`).

- `RestoreCredentials` in `:core:data` uses Android's Credential Manager Restore Credentials API (`androidx.credentials`) to transfer a 256-bit wrapping key in the WebAuthn `user.id` (`response.userHandle` on retrieval), trying `isCloudBackupEnabled = true` first and falling back to `isCloudBackupEnabled = false` on `E2eeUnavailableException`.
- `TinkCredentialCipher` wraps its Tink keyset with that 256-bit key into `credentials_restore.xml` (`wrapped_keyset`) and marks `has_synced_restore_credential = true`.
- When migrating to a new phone, a two-tier restoration flow unlocks the backed-up keyset and re-wraps it with the new phone's Android Keystore master key:
  1. **Tier 1 (background):** `HeadroomBackupAgent.onRestoreFinished()` runs `DataGraph.onRestoreFinished()` synchronously via `runBlocking`, unlocking the keyset and rescheduling periodic sync, reset alarms and reset reminders before the user opens the app.
  2. **Tier 2 (foreground):** `MainActivity.onCreate()` and `DataGraph.start()` call `DataGraph.reconcileRestoreCredentials()` to retry keyset restoration if background restoration did not complete, refresh restored accounts, and create a restore credential when the user is already signed in.
- Signing out of the last account calls `RestoreCredentials.clearRestoreCredential()`, which clears `credentials_restore.xml` and calls `CredentialManager.clearCredentialState(ClearCredentialStateRequest(TYPE_CLEAR_RESTORE_CREDENTIAL))`.

## Reset island (experimental)

The opt-in reset island expands from the camera cutout after a reset while Headroom runs in the background.
The black pill shows the provider logo and one line of text, then contracts.
The `island` package in `:app` owns its UI and Android service.

- `ResetIsland` in `:core:data` defines the interface. `AndroidResetNotifier` offers resets to it before posting notifications.
  When the island displays a reset, the notifier uses a quiet channel to avoid a second pop-up.
  `:core:data` has no dependency on `:app`.
- `AppResetIsland` implements that interface in `:app`.
  `IslandConditions.blockedBy()` blocks display when disabled, unavailable, screen-off, landscape, foreground or Do Not Disturb conditions apply.
  `Overlay` mode also blocks display on locked devices.
- `resolveIslandMode()` selects `Accessibility` when the service connects, then `Overlay` if `SYSTEM_ALERT_WINDOW` permission allows it.
  Otherwise it selects `None`, and Headroom uses a heads-up notification.
- `IslandHub` carries in-process requests. `ResetIslandService` reports its connection and collects requests.
  This accessibility service requests no events or window content. Its overlay can draw above the status bar, notification shade and lock screen.
- `islandGeometry()` calculates the pill geometry from the camera cutout and screen size without side effects.
- `AndroidIslandOverlay` supports devices whose administrators block accessibility services.
  It creates a `TYPE_APPLICATION_OVERLAY` window from a window context, sized by `overlayIslandGeometry()` to match the pill.
  This window draws below the status bar and cannot appear on the lock screen.
  The window accepts touch because Android limits untouchable overlays to 80% alpha, which makes black look grey.
  Tapping opens Headroom; swiping up dismisses the pill.
- A watchdog removes the overlay a few seconds after the longest animation can end.
  Android also removes windows when their process dies. The overlay must not remain after its animation.
- A WorkManager worker checks resets. Android can freeze background processes while the pill remains visible.
  `AndroidResetNotifier` posts the notification, then waits for `ResetIsland.awaitIdle()` to confirm overlay removal.
  The worker coroutine keeps the process active during that wait, about five seconds.
