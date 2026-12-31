# Headroom Hub: design of milestone 1

**Status:** 2026-12-30. All steps of the [order of work](#order-of-work) are done. The owner uses a hub with real accounts. The first Headroom release after 1.7.0 has the first official hub, and the Hub page in the Mac app.
The product decisions are in the epic, [rock3r/headroom#122](https://github.com/rock3r/headroom/issues/122). This document says how to build its first milestone.

Milestone 1 is a hub on Linux that owns the accounts, reads the quotas and uses the resets, and a Mac app that connects to it over the local network or Tailscale.
The phones are the first part of milestone 2: see [The Android app](#the-android-app) and [The iOS app](#the-ios-app). [Access from other networks](#access-from-other-networks) is the second part. Push comes later.

## Summary

- The hub is a JVM server built with Ktor and Netty. It reuses `:core:model`, `:core:quota`, `:core:auth` and `:core:storage`, and keeps everything in one SQLite database.
- Apps talk to it with JSON over HTTPS. The hub sends its whole state each time something changes, through server-sent events (SSE).
- The hub makes its own certificate, and the app accepts only that one. A test on macOS confirmed that this works for IP addresses and `.local` names.
- **Resets:** the hub chooses the exact reset, saves that choice, and only then sends the request. If it cannot know what happened, it stops and asks the user.
- **Accounts:** at each moment, either the app or the hub owns an account. Only the owner contacts the provider.
- **Updates:** a new version contacts no provider until it has proved that it works. After that, the hub never goes back to old data.

## Rules that must always hold

Each later section must follow these rules. The [tests](#tests) check them.

1. One decision uses at most one reset, and automatic use takes only the one that is about to expire. The second half has one exception, for [Z.AI](#automatic-use). The rule holds across retries, restarts, updates, moves, and two devices that act at the same time.
2. A request that may have used a reset is never treated as failed. It is `Unconfirmed` until there is proof.
3. The hub never sends an unconfirmed attempt again by itself.
4. Only one party uses a sign-in. If the owner is not certain, nobody uses it.
5. Provider tokens go into the hub, and never come out.
6. After a new version has contacted a provider, older data is never restored by the hub.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `:hub:protocol` | Kotlin Multiplatform | Message types, version rules, pairing link format. No dependency on `:core` modules |
| `:hub:client` | Kotlin Multiplatform | The app's side: pinned connection, live state, and hub versions of the app's controllers |
| `:hub:server` | JVM | The server, dashboard, scheduler and database |
| `:hub:launcher` | JVM, no libraries except Kotlin's own | Checks, starts and rolls back versions of the server |

The messages are separate types, not the classes of `:core:model` or the database entities. Those can then change without breaking the protocol.

### Changes to existing code

| Where | Change | Why |
|---|---|---|
| `:core:quota` | Split `redeem()` into **prepare** and **send**. See [Resets](#resets) | Today Codex and Grok choose the reset inside `redeem()`, so the hub could not save the choice first |
| `:core:quota` | Return "used", "not used" or "unknown" from **send** | Today `Failed` can mean that nothing was used, or that the answer could not be read |
| `:core:storage` | Add a JVM opener with the bundled SQLite. Make the entities, queries and the two Room repositories visible to the hub: they are `internal` today | Today the JVM target opens a database only in tests, and the hub needs its own tables in the same database. A test on macOS and Linux confirmed that a hub database can include the shared tables |
| `:core:auth` | Add a device code sign-in for Grok, next to the browser one | It needs no redirect to the user's computer, so it also works from the dashboard. See [Provider sign-in](#provider-sign-in) |
| `:core:storage` | Add a strict export of an account | The current reads treat an unreadable sign-in or file as missing |
| `:core:auth` | Split `BrowserSignIn`: the PKCE verifier and code exchange in one part, the `localhost` listener in the other. Let the listener reserve its port before it knows `state` | The first part runs on the hub, the second in the app |
| `:shared` | Put sign-in, account changes and reset actions behind interfaces that do not return tokens | `Headroom` builds `SignInManager` and `RealSignInController` itself, and their sessions return a `TokenSet` to the app |
| `:shared` | Move the rules of `HeadroomAutoResets` that do not concern the screen to common code outside `:shared` | The hub needs them without the app's screen state |

The bundled SQLite library has Linux builds for x64 and arm64. Both need glibc, so the container image cannot use Alpine.

## Protocol

### The part that never changes

An app must be able to recognise and update a hub of any age. So these parts can never change:

| Part | Content |
|---|---|
| `GET /hello`, no sign-in | `product`, `hubId`, `hubVersion`, `protocol.major`, `protocol.minor`, `canUpdate` |
| `POST /update`, device token | Empty body. Starts an update to the newest release. Answers `202`, or `409` when one is already running |
| `GET /update`, device token | `state`, `targetVersion`, `message`. `state` is `idle`, `downloading`, `waiting`, `restarting` or `failed`. An unknown value counts as "in progress" |
| Errors | `401` for a token that is not valid, `403` when this device may not do it |
| Sign-in | The header `Authorization: Bearer <device token>` |
| Certificate check | The SHA-256 fingerprint from the pairing link |

A new Mac app may meet an old hub that it has never paired with. It then has no token, and cannot call `/update`. The app shows the hub's version and asks the user to update the hub in its dashboard. The dashboard belongs to the hub, so it always works with the hub's own version.

### Version check

`GET /hello` is the first call on every connection. The app then checks that `hubId` is the hub it paired with, before it sends its token.

| Hub compared with the app | What the app does |
|---|---|
| Same major version, minor version high enough | Connects |
| Lower major version, or minor version below what the app needs | Refuses, and offers to update the hub |
| Higher major version | Refuses, and asks the user to update the app |

A minor version can only add things. Both sides ignore what they do not know. Removing something, or changing what it means, needs a new major version.

### Endpoints

All of these need a device token, except `POST /v1/pair`.

| Endpoint | Use |
|---|---|
| `POST /v1/pair`, `DELETE /v1/device` | Pair and unpair this device |
| `GET /v1/events` | The state, and each change to it, as SSE |
| `GET /v1/notices?after={number}` | Messages that the user must not miss |
| `POST /v1/refresh` | Sync one account or all. Only for a refresh that the user asked for |
| `GET /v1/accounts/{id}/history?window={id}`, `GET /v1/reset-events` | Usage history of one limit, and used or expired resets |
| `PATCH`, `DELETE /v1/accounts/{id}`, `PUT /v1/accounts/order` | Rename, remove and sort accounts |
| `PUT /v1/accounts/{id}/resets/attempts/{key}` | Use a reset |
| `POST …/attempts/{key}/check`, `/retry`, `/close` | Deal with an unconfirmed attempt |
| `PUT /v1/accounts/{id}/resets/asks/{key}` | Ask Z.AI for another reset |
| `POST /v1/accounts/{id}/resets/confirm` | Say that the resets of a moved account are right, and clear its `needs check` mark |
| `PATCH /v1/settings` | Automatic resets, sync interval and history length. The state holds the current values |
| `POST /v1/sign-ins`, then `/{id}`, `/{id}/proof` and `/{id}/choice` | Sign in to a provider: start, look or cancel, send the result, and say if it is the same account |
| `PUT /v1/moves/{id}`, then `/commit`, `/abort` | Move accounts to the hub |

### Live state

Each SSE message holds the whole state for this device: accounts, quotas, resets, attempts, settings, capabilities and the number of the newest notice. Attempts stay in the state for a day after they finish, so a fast one is not missed. History is not included.
The app replaces what it had. Each state has a number that only grows, also after a restart, and the app ignores a state with a lower number. There are no partial changes that could get lost. A household has few accounts, so the messages stay small.

The hub registers the listener before it reads the first state. A change in between then causes one extra message, not a lost one.
The hub sends a comment every 20 seconds. After 60 seconds of silence the app shows the hub as unreachable and connects again.
Unpairing a device closes its stream at once.

Notices, such as "Headroom used a reset", have a growing number and are kept for 30 days. Each app remembers the last number it showed. If the app was away for longer, it says that older messages are gone.

### Headroom Desk

The [ESP32-S3 dial](../../desk/README.md) requests read-only access during pairing.
It checks the device status before subscribing to live state and stops if write access
is enabled. On the LAN it reuses the pinned TLS connection for the event stream.
The dial shows the last reading as offline after 50 seconds without data or heartbeats.

### Capabilities

The hub sends a list of names for each account, and one for the hub itself.

- **Account:** `refresh`, `useReset`, `askForReset`, `confirmResets`, `signInAgain`, `rename`, `remove`, `linkZCode`, `linkCursor`
- **Hub:** `addAccount`, `sortAccounts`, `moveAccounts`, `changeSettings`, `updateHub`

A name is in the list when the provider supports it **and** this device may do it. The hub checks this again on every request.

A device can make all changes, or it is **read-only**. A read-only device sees the same state, history and notices, but all its lists are empty, also those of attempts. The hub refuses every change from it, including an update of the hub. It can still leave the hub.
There are two ways to make a device read-only:

- The device asks for it when it pairs, with `"readOnly": true` in `POST /v1/pair`. The page with the number then says so.
- The user selects **Access** next to the device in the dashboard. This works at any time, and an open stream gets the new lists at once.

Only the dashboard can take the limit away again. A device can never ask for more. `GET /v1/device` says whether the device is read-only. A hub without this feature ignores the wish, so a device that needs it must check that answer.
This is for small displays: somebody who takes one may be able to read its token. With that token they can see the user's limits until the user removes the device, but they cannot use a reset or remove an account.

The current reset screens check the pool, the sign-in and whether the account is busy. In hub mode they check the capability as well.
If the app does not know an account's provider, it shows the account's name and asks the user to update Headroom. The current `Account` type cannot hold such an account, so the app keeps it in a separate list.

## Connection security

### The hub's certificate

At first start the hub makes a P-256 key and a self-signed certificate. The app accepts exactly the certificate whose SHA-256 fingerprint was in the pairing link. It does not check the name or the dates, and it follows no redirects.
The certificate is valid for 825 days, because macOS refuses a longer one in a browser. After that, a browser also warns about the date. The app goes on as before.

We tested this on macOS with a small signed app bundle, `URLSession` and no exceptions in `Info.plist`:

| Address | Right fingerprint | Wrong fingerprint |
|---|---|---|
| `127.0.0.1`, `localhost` | Connects | Refused |
| Local network IP address | Connects | Refused |
| `<mac>.local` | Connects | Refused |
| Tailscale IP address (`100.x`) | Connects | Refused |
| Public DNS name that points to `127.0.0.1` | **Refused by macOS** | Refused |

The same rules work through Ktor's Darwin engine, which the app will use. The right fingerprint connects and a wrong one is refused. We tested this on `127.0.0.1`, a `.local` name, the Mac's local network and Tailscale addresses, and a Linux virtual machine on the same Mac.
We tested SSE on `127.0.0.1`: events arrived within 10 ms, a wrong fingerprint was refused, and a stream that carried only comments stayed open for 80 seconds.
We have not tested SSE on the other addresses.

A firewall app can block the connection without an error. On the test Mac, Little Snitch held the first connections until the user allowed them, and the app saw only a timeout. So when the hub does not answer, the app's message must also name a firewall as a possible cause.

So milestone 1 supports IP addresses and `.local` names only. Full DNS names, such as Tailscale's `ts.net`, need a certificate that macOS already trusts. That is a second way to prove who the hub is: see [Access from other networks](#access-from-other-networks).
If the hub's certificate changes, every device must pair again.

### Access from other networks

A paired app can reach its hub through a Cloudflare Tunnel, with Cloudflare Access in front of it. The [guide](../HUB-AWAY-FROM-HOME.md) says how the owner sets it up.

**The hub gives the way to devices that are already paired.** The owner enters the public name and the service token in the dashboard. `GET /v1/device` then has them in `outside`, but only for a device that has entered its number. So the pairing link does not change, no device has to pair again, and a link that somebody steals does not contain the token. Pairing still happens in the hub's own network. The hub keeps the values encrypted with the master key. An app keeps them with its device token.

**The hub checks before it saves.** It calls itself at the public name, first without the token. If it answers, nothing protects the name, and the hub refuses. It never shows the secret again.

**The app looks at home first.** It asks all local addresses. It asks the public name when all of them have failed, or after 1.5 seconds. So Cloudflare normally sees nothing while a device is at home.

**At the public name, the certificate belongs to Cloudflare.** The app therefore checks it like that of any website, and not by the fingerprint. It follows no redirects and keeps no cookies, because the service token must go to one server only.

**Only an answer of the hub counts.** Every answer of a hub has the header `Headroom-Hub` with the hub's ID. An app that comes from outside takes an answer without it as silence. Cloudflare Access answers `401`, `403` or a redirect when it refuses a token. Without the header, an app could think that the hub has removed the device. The header does not prove who the hub is. The certificate does that.

**Cloudflare can read the traffic.** We accept this for the owner who chooses it, and the guide says so.

All devices have the same service token. It opens only the way to the hub, which still asks for the token of the device. The dashboard does not work at the public name, because the hub does not know this name as its own address.

### Pairing

Any web page can open a `headroom://` link, and another app can register the same link type. So a link alone must not be enough to connect, on either side.

1. The user selects **Add device** in the dashboard. The hub makes a random 128-bit code. It works once, for 10 minutes. The hub keeps it in memory only, so a restart ends it.
2. The dashboard shows a link with the hub's ID, addresses, code and certificate fingerprint. It also shows the text to paste.
3. The app shows the hub's address and asks for confirmation. It contacts nothing before that.
4. The app sends the code and a device name, and says if it only wants to read. The hub creates a device that waits, and returns a device token of 256 random bits. If the name is taken, the hub adds a number, such as "Studio 2". A waiting device can only send a number, ask if it is paired, or leave. It cannot read anything. After 10 minutes the hub deletes it.
5. The hub chooses six random digits. Only the dashboard shows them, next to the name of the device. The hub never sends them to the app.
6. The user types the digits into the app, and the app sends them to the hub. The right number connects the device, and both screens say so. There is no second step. After the third wrong number the hub deletes the device, and the link cannot be used again.
7. Only now can the device read the state and use its capabilities, and only now does the app offer to move accounts.

If another app steals the link, it can use the code, but it does not know the digits. It has three tries, so its chance is 3 in a million for each link that the user makes. The user's own Mac then says that the link was used already. The dashboard says to select **Refuse** when the user's own Headroom does not ask for a number.
If an attacker sends a link to their own hub, the user's dashboard shows no new device and no number.
One risk stays: an attacker can show a link **and** a number, and persuade the user to type it. The app therefore says that the number must come from the user's own dashboard. Before a move it shows the hub's address again and says that it will receive all sign-ins.

Until 27 December 2026, both sides calculated the number from the link and a random value from the app, and the user also had to select **Approve**. We changed this after a design review. An app that had only the link could calculate the same number, so the number proved nothing. We tested this with a script. The second step also confused people: the app said that the number was right while the Mac was not connected yet.

**After pairing, both sides say what is true now.** The dashboard shows when the hub last heard from each device, and loads its list again when a device connects or leaves. The Mac asks the hub when the Hub page opens, when the app comes to the front, and every 15 seconds while the page is visible. If somebody removed the Mac in the dashboard, the page says so.

**When something goes wrong,** the Hub page always shows one card: what happened, the hub's address, one main button, and at most one other button.

- **Another certificate or another hub** is a warning. The card offers a new link. It does not offer to try again or to open the dashboard, because that page could belong to an attacker.
- **No answer:** the app also looks at this Mac. It says when there is no network. It opens System Settings when macOS does not let the app reach the local network.
- **A link that no longer works** leads to the dashboard, where the user makes a new one.
- **A Mac that was removed** keeps its old connection until a new link works, or until the user selects **Forget This Hub**.

The Mac keeps the token in the Keychain. The hub stores only its hash.

### Dashboard

The dashboard is a set of pages made on the server, with little JavaScript. It uses the same port and certificate as the API. It has the colours, shapes and font of the apps, and follows the light or dark setting of the browser. Every page works without JavaScript. The one script sends the forms and shows a mistake in place, fills in the code from the log's link, shows and hides a password, copies text, shows that the hub is busy, counts down times, and loads a page again when something about a device has changed. The browser loads everything from the hub itself.
A browser warns about the hub's own certificate. The hub prints the fingerprint in its log, so the user can compare it with the one that the browser shows. The setup page tells how. It does not show the fingerprint itself, because a false hub could show the right one too.

- **First setup:** the hub writes a link with a setup code to its log, one line for each local address. The code is valid for 30 minutes and works once. A restart makes a new one, until setup is done. The code is after the `#` in the link, so the browser does not send it. The page puts it in the form and removes it from the address bar.
- **Codes in the log:** a code has 8 letters and digits, because the user may have to type it. That is 40 bits, so wrong codes have the same waiting times as wrong passwords.
- **Forgotten password:** the owner makes an empty file with the name `reset-password` in the hub's data folder. The sign-in page links to a page that shows the full command. The hub then deletes the file and writes a link with a new code to its log. This needs access to the hub's computer, and a browser alone can do nothing. The new password ends all sessions. The devices, the accounts and the hub's identity stay. The page with the command shows the path of the data folder to everyone who can open the hub.
- **Local network only:** during setup, the hub refuses public source addresses, public addresses in the `Host` header, and requests with proxy headers. Of the names in `Host`, it accepts only those that belong to a local network or to Tailscale, such as `hub.local`. This stops mistakes. It is not proof: a container can see only the address of its own network, and an attacker can write any `Host`. The Compose file that we provide therefore opens the port only on the address that the user enters, and the guide says not to forward it. We tested this with Docker 26.1 and Podman 5.4: the port answered on that address, and was refused on the others. The code is the real protection.
- **Away from home:** a page in the settings takes the public name and the service token: see [Access from other networks](#access-from-other-networks).
- **Password:** stored with PBKDF2-HMAC-SHA256, 600,000 rounds, and encrypted with the master key. It has at least 12 characters. After five wrong passwords in a row, an address must wait 2 seconds. Each further one doubles the wait, up to 15 minutes. Other addresses do not wait, so nobody can keep the owner out from another device.
- **Session:** a new random ID at each sign-in, in a cookie with `HttpOnly`, `Secure` and `SameSite=Strict`. It ends after 12 hours, at sign-out, or when the hub restarts. Requests that change something also need a matching `Origin`. A device token never opens the dashboard.
- **Content:** names of accounts and devices come from outside. The pages escape all values, and the content security policy allows only scripts, styles, images and fonts from the hub.
- After setup, the dashboard accepts only the hub's own addresses in the `Host` header. This stops DNS rebinding attacks. These are the addresses of the machine, the one that the first setup used, and the ones in `HEADROOM_HUB_ADDRESSES`. The API does not need this check, because it uses no cookies. The server uses only HTTP/1.1, because HTTP/2 has no `Host` header.

## Secrets

Each secret is encrypted with AES-256-GCM, a new random nonce each time, and the hub's 256-bit master key. The record's type and ID are part of the check, so an encrypted value cannot be moved to another record.

This covers everything that gives access: provider credentials with their extra fields, ZCode and Cursor sign-ins, sign-ins in progress, moves that are not finished, and the certificate's private key. They are encrypted **before** they are first written. The hub writes no secrets to temporary files.

| Host | Where the master key comes from | Somebody has the database or a backup | Somebody has the whole disk |
|---|---|---|---|
| systemd with TPM2 | `LoadCredentialEncrypted=` | Protected | Protected |
| systemd without TPM2 | `LoadCredentialEncrypted=` | Protected | **Not protected**: the host's key is on the same disk |
| Docker or Podman | A mounted secret file | Protected, if the backup does not include the file | **Not protected**, if the file is on the same disk |

The last column follows from where the keys are stored. The epic promises protection for stolen disks, and that is true only with TPM2, with a key on another disk, or with disk encryption. The setup guide must say this.

- The install script does not bind the key to the state of the firmware (no PCRs). Otherwise a firmware update could lock the hub out of its key.
- `systemd-creds` exists since systemd 250. On an older system the install script stops, and offers no weaker way.
- The hub does not need root to read the key. We tested `LoadCredentialEncrypted=` with systemd 257, with `User=` and with `DynamicUser=yes`. The service could read the key but not change it. With a wrong credential name, the service did not start. The test machine had no TPM2.
- The key is one line of Base64 in a file. `openssl rand -base64 32` makes one.
- Without a master key, the hub does not start. It never makes one by itself.
- The hub stores a check value. With the wrong key it stops, and changes nothing.
- When the key is lost, the sign-ins are lost too. The history is not encrypted and stays.
- The hub warns when the key file is in the data folder.

The log uses a list of fields that may be written, and leaves out all others. It never contains the bodies or query strings of pairing, move and sign-in requests. The only secrets that are printed on purpose are the codes for the first setup and for a new password.

## Data

The hub uses **one** SQLite database. It has the existing tables for accounts, snapshots, history and reset events, and the hub's own tables for devices, credentials, attempts, automatic use, moves, notices and settings.
One transaction can then cover a used reset and its history event, or a whole move. The hub's tables are defined in `:hub:server`, so the apps' database does not get them.
A change to a table of the apps also changes the hub's database. After the first release with a hub, each change needs a new version and a migration in both. `HubDatabaseFormatTest` fails when the hub's format changes without them.

- SQLite runs with `synchronous=FULL`, so a saved attempt also survives a power failure. Room does this only without write-ahead logging, so the hub does not use that.
- A lock file stops a second hub process from using the same folder.
- The credential table implements the `TokenStore` contract. It keeps the last revision number after a delete, because revisions may only grow.

### Refreshing sign-ins

Some providers replace the refresh token each time it is used. If the new token is lost, the sign-in is lost.

- In our tests, Claude, Codex and Grok returned a new refresh token at each refresh. JetBrains AI returned none.
- JetBrains AI also sends a new refresh token when the audience changes, and the code does not store it. In our test the old one still worked right after three such changes. JetBrains does not promise this. If a refresh fails there, the hub asks for a new sign-in.
- One component on the hub refreshes sign-ins, with one lock per credential. ZCode and Cursor sign-ins use it too.
- A refresh that has started always runs to its end and saves the result, also when the caller has gone or stopped waiting.
- Before the request, the hub saves that a refresh has started. After a restart it can then tell a refresh that was interrupted from a sign-in that the provider ended.
- If the hub stops between the provider's answer and the save, the new token is gone. No design can fully prevent this. After the restart, the hub tries the old token once more, because the provider may never have got the request. If the provider refuses it, the hub shows that the account needs a new sign-in, and why.
- A hub that is told to stop waits up to 8 seconds for refreshes that have started.

## Syncing

One scheduler on the hub syncs all accounts. The interval is in the hub's settings, with the Mac app's default, and can be "only when I ask".
It also syncs an account 15 seconds after one of its limits resets, and retries an account that failed once, after 90 seconds. Today's Mac app retries only when no account got new numbers, so this rule is new.

In hub mode the Mac app's own scheduler is off. After sleep or a network change, the app only connects again. Three Macs that wake up then cause no requests to providers.

## Resets

### What is different from today

The apps' current code is made for one device and a short time. Five parts of it are not safe enough for a hub:

| Today | What could go wrong on a hub |
|---|---|
| Codex and Grok choose the reset inside `redeem()` | The choice cannot be saved before it is used |
| `AttemptTargets` keeps the newest 16 attempts for all accounts of a provider | An older attempt loses its target. A retry could then use a second reset |
| `ResetAttemptMemory` forgets a key after 10 minutes | A later request could use a second reset |
| `Failed` includes answers that could not be read | The hub would try again, although the reset may be gone |
| If Codex's list cannot be read, the request goes out without a credit ID | An automatic attempt could use a reset that expires much later |

### Prepare, save, send

1. **Prepare.** The hub reads the provider's current resets and chooses one. For automatic use, it must be the reset that is about to expire. If the hub cannot be sure of that, it does not go on.
2. **Save.** It writes the attempt with its key, account, pool, the chosen reset and its expiry. It also saves what a later check needs, such as Claude's number of resets from before.
3. **Send.** It checks the time once more and sends exactly what it saved. HTTP retries and redirects are off for this request.

```mermaid
stateDiagram-v2
    [*] --> Sending: target saved before the request
    [*] --> NotUsed: nothing to send
    Sending --> Used: provider confirmed it
    Sending --> NotUsed: clear no, and no earlier send is uncertain
    Sending --> Unconfirmed: anything else, or hub restarted
    Unconfirmed --> Used: proof found
    Unconfirmed --> NotUsed: proof found
    Unconfirmed --> Sending: user retries, same key and target
    Unconfirmed --> Closed: user closes it, or the reset has expired
```

The hub does not save the time between "prepare" and "send" as a state of its own. If it stops there, nothing is saved, and nothing was used.
A request that ends before the send is saved too, as `NotUsed`. So the same request can never be sent later.

Only answers on a fixed list for each provider count as "clearly said no". Everything else is `Unconfirmed`: timeouts, server errors, and answers that the hub does not understand.

**A "no" to a retry says nothing about the first try.** So `Sending` can become `NotUsed` only if no earlier send of this attempt is still uncertain. Otherwise the attempt goes back to `Unconfirmed`. The Z.AI code already follows this rule today.

### Two devices, one decision

A key protects against sending the same request twice. It does not help when two people confirm on two Macs, because each Mac makes its own key.

So each pool in the state has a **ticket**, a random value. A request must include the ticket that the user saw. The ticket ends when an attempt starts sending, and when a sync finds other resets than before.
A request with an old ticket is refused. The app shows the new numbers and asks again.

After a used reset, the pool has **no** ticket until the hub has read the resets again and the used one is gone. A normal sync is not enough: today the repository keeps the old resets when only their part of the sync fails.
If the provider still shows the used reset after 10 minutes, the hub gives no normal ticket. It sends a `doubt` in its place: a ticket together with the time of the earlier use. The user can choose **Use another reset anyway**. This names the earlier use, and warns that the number may be old and that a second reset may be used. In the prepare step the hub also checks that the reset that the user saw is still the one it would use.

- An account handles one attempt at a time. Other requests are refused as `busy`.
- Automatic use waits at least three minutes after a used reset, as today.
- While an account has an unconfirmed attempt, it takes no new one.
- The hub refuses with status 409 and a reason: `busy`, `oldTicket`, `otherRequest` or `notPossible`. It saves nothing for these.
- The answer to a request comes when the attempt is over. If the app got no answer, it sends the same request again, and gets the same attempt.
- The same key with the same content returns the saved attempt, and sends nothing. The same key with other content is an error.

### Unconfirmed attempts

What the hub can find out depends on the provider:

| Provider | Check without using anything | Retry with the same key |
|---|---|---|
| Claude | Fewer resets than before: used. Otherwise unknown | **Off.** Expected answer: `already_used`, but we do not know for how long |
| Codex | Not possible today | **On.** Same key and credit ID. Expected answer: `already_redeemed` |
| Grok | Token gone before its expiry: used. Token still there: unknown, as the provider may be slow | **Off** until a real reset has been used once. Same token only, as Grok takes no key |
| Z.AI | Not possible today | **Off.** Same key, but we do not know for how long Z.AI remembers it |

The table comes from the current code, not from provider documents. `check()` exists only for Claude, so Grok's check must be written.
A missing reset can also mean that another program used it. Headroom shows it as used in both cases, because it is gone.
**Try again** is on for a provider only when the request names one reset that can be used only once, or when the provider remembers the key for a known time.

- **Codex** meets the first condition: the request names one credit. The source of OpenAI's own client also says to send the same key again when it retries an attempt.
- **Z.AI** meets neither. Its request names only a type of reset. Z.AI's own app, ZCode, sends the same key again when the user retries, but nothing says for how long the server remembers it.
- **Claude and Grok** each name one reset, but we have no proof yet that it can be used only once.

We read the source of the clients and the public documents. We found no provider that says how long it remembers a key. The 10 minutes for which today's app keeps a key say nothing about the provider.

The user gets up to three choices: **Check again**, **Try again** and **Close**. **Close** warns that the reset may be gone, and frees the account.
When the attempt's reset has expired, the hub closes the attempt itself after it has read the resets again. Some resets have no expiry date, and then only the user can close it. A closed attempt can never be retried, and its opportunity for automatic use counts as used.

Attempts that are not finished are never deleted. For finished ones the hub keeps the key and the result for good, so an old request can never count as new.

### Automatic use

The hub runs one scheduler. It looks once a minute, and at once after a change of the setting. Each account has its own turn, so a slow provider does not delay the others. Each time it finds the resets to use from the saved numbers and attempts. Automatic use is off by default. The owner chooses 60, 30, 15 or 5 minutes before the reset expires, as in the Mac app today.

- `ResetUsePolicy` still decides. The hub starts with at least two minutes left, and sends with at least one.
- Resets of a pool that expire within one minute of each other count as **one** opportunity, as today. The attempt itself says which opportunity it is for, and the hub saves it before it sends the request. After a restart it cannot use a second one.
- A new automatic attempt for the same opportunity is allowed only after `NotUsed`.
- The account syncs right before. Without new numbers from the provider, the hub does not use the reset.
- When the answer gets lost, the hub settles its own attempt. It checks, or for Codex sends the same request again. It never closes an attempt by itself before the reset has expired.
- The user gets a notice when a reset was used, when nobody knows, and when it could not be used. A failure that may pass is worth a notice after three tries, or when little time is left.
- **Clock:** the hub compares its clock with the `Date` header of the answer in the prepare step, and adds the length of that request, and one second because the header has no fractions, as uncertainty. It uses the later time of the two, and counts on with a clock that does not jump. The whole send has a time limit, so a slow connection cannot carry it into the last minute. Without a `Date` header, it does not use the reset, and sends a notice.
- Z.AI's request names only the type of reset, not one reset. If the user uses one in ZCode between the check and the send, the hub could use the next one, which expires later. The time between them is short. Today's app has the same risk, and this design keeps it. The setting must say so for Z.AI.
- The owner changes the setting in the dashboard or in a connected app. The page in the dashboard says to turn automatic use off first in each app that is not connected.

### Asking Z.AI for another reset

The hub asks only when the user asks for it in an app. It never asks by itself.

- The app sends a new random key for each decision of the user. The same key again gives the same answer, and Z.AI gets no second request.
- The hub saves the key before the request goes out. When the answer is lost, or Z.AI has a failure that may pass, the next request has the same key for Z.AI. This stays so when the hub cannot send that request, or when Z.AI refuses it because of the sign-in or too many requests.
- The hub keeps all keys and their answers. A late repeat from any device gets the saved answer.
- The hub saves when the next request may go out. Before that time it answers "not yet" itself, for every device, also after a restart.
- One account has one request at a time. Another device gets the answer that the hub is busy.
- After Z.AI has given a reset, the hub syncs the account.
- An account has the capability `askForReset` when its ZCode sign-in works. An app without this capability does not show the button.

### In the app

The app reads open attempts from the hub's state, not from its own memory. After a restart, or on another Mac, the user sees the same attempt with the same choices.
In hub mode the app does not record reset events, does not wait for numbers to settle, and does not run automatic use. The hub does all three.

## Provider sign-in

Claude, Codex, Grok and JetBrains AI can send the browser to the user's own computer, at `localhost` or `127.0.0.1`. The hub uses this way for Claude, Codex and JetBrains AI:

1. The app reserves the port that the provider needs, from its own built-in list.
2. The app calls `POST /v1/sign-ins` with the provider and port. The hub checks the port against its own list.
3. The hub makes the PKCE verifier and `state`, and returns the page to open and the `state`.
4. The app checks the page before it opens it: HTTPS, a host on its built-in list for this provider, and the expected redirect address and `state`.
5. The app receives the code, and sends the code and `state` to the hub.
6. The hub exchanges the code and saves the credential. The app then shows the result in the browser.

**Grok uses a device code on the hub.** The user opens xAI's page on any device and types a short code, and the hub asks xAI for the result. xAI's own command-line app offers this for servers. We tested the whole way with the client ID that Headroom already uses: sign-in, reading the quota and a refresh.

Pages for device codes, ZCode and Cursor have no redirect address or `state`. For these the app checks only HTTPS and the host.

- A sign-in lasts 10 minutes, works once, and belongs to the device or dashboard session that started it, one provider and one account.
- At the end the hub checks again that the device is still paired. When the user signs in to an existing account again, the account must still exist, and this never creates a new one.
- In the dashboard, the user pastes the address of the failed page. It must contain the right `state`. This is also true for the code that Claude shows, which has the `state` at its end.
- ZCode and Cursor sign-ins start at the account that needs them. The user signs in at the service's page, and the hub finds out by itself. In the API, the request names the service in `link`.
- Device codes and API keys work the same way in the app and the dashboard.

### When is it the same account?

Two hub accounts for one subscription would each have their own lock, and could use two resets. So the hub has one identity for each subscription, and the database allows it only once:

- The provider and its account ID. For Claude, also the organization.
- For API keys, a keyed hash of the key. Two keys of one subscription look like two accounts, so the hub asks the user when a second key for the same provider is added.
- Kimi names the user only in its access token. Headroom reads that ID without checking the signature, and uses it only to compare accounts. When the hub starts, it also fills in the identity of accounts that an earlier hub saved without one.
- ZCode and Cursor sign-ins have their own identity, and can be linked to one account only. A new sign-in must be for the same ZCode or Cursor account as before. To change it, the user removes the account and adds it again.
- Without any ID, as with Copilot, the hub asks the user.
- While the user is not sure, the hub adds the account and shows its quotas, but uses no resets for it, neither by hand nor automatically.
- Each saved attempt names the identity that got the request, including the ZCode sign-in. A check or retry with another identity is refused.

This applies to sign-ins and moves. The check is part of the transaction that saves the account.

## Moving accounts

### Who owns an account

The app has a saved mode: **local**, **moving** or **hub**. It reads the mode at start, **before** it creates anything that can contact a provider.
In **moving** and **hub**, a gate below all provider calls is closed. It covers syncs, resets, checks, Z.AI requests, refreshes of sign-ins and background work.

```mermaid
sequenceDiagram
    participant App
    participant Hub
    App->>App: save "moving", close the gate, wait for running calls
    App->>Hub: PUT move: accounts, sign-ins, history, attempts
    Hub-->>App: saved, not active, list of what arrived
    App->>App: compare the list, save "commit pending"
    App->>Hub: commit
    Hub->>Hub: one transaction: check identities, activate all
    Hub-->>App: receipt
    App->>App: save "hub", then delete local sign-ins and accounts
```

- On the hub, a move is `prepared`, then `committed` **or** `aborted`. The first of the two wins, for good. All calls can be repeated.
- Only the device that prepared a move can commit it, and its content cannot change.
- If the hub refuses a commit, it has changed nothing, and the move stays `prepared`. The app can try again, or abort.
- An abort of a move that the hub does not know is saved too. So a request that arrives late cannot start it.
- The hub also aborts a prepared move when its device is removed.
- **Before "commit pending"** the app never sent a commit. The user can cancel, also when the hub cannot be reached. The app first saves that this move ID is finished and can never be committed. Then it opens the gate.
- **After "commit pending"** a timeout proves nothing. The app opens the gate only if the hub says `aborted`.
- If the hub is lost after "commit pending", nobody can know who owns the sign-ins. The app offers to wait, or to delete them and sign in again. It never uses the old ones.
- After such a new sign-in the hub may still be running and using resets for the same subscription. So the app remembers the providers of that move, and uses none of their resets until the hub answers, or the user confirms that the hub is switched off for good. It cannot tell the accounts of one provider apart after a new sign-in.
- If the app stops before "commit pending", the move is cancelled at the next start. If it stops later, it asks the hub again.
- If the app cannot read its own record of a move, it keeps the gate closed, because the accounts may be the hub's.
- The hub deletes a prepared move after 24 hours, with its sign-ins. A later commit gets `aborted`.
- The app saves "cleanup pending" together with "hub", and removes it only when all old sign-ins and accounts are gone. It tries again at each start. This mark also stays when the user leaves the hub, and the gate stays closed until then.

### What moves

The export must be complete, or it stops with the reason. A locked Keychain or a damaged file is an error, not an empty value.

- The user chooses the accounts to move. The app names the others, and warns that they will be removed.
- For each account: sign-in, ZCode and Cursor sign-ins, history, reset events, open attempts with their targets, and the list of resets that automatic use has handled.
- Today's app keeps some parts of an attempt only in memory, so nobody can tell if an old attempt is missing. Step 2 of the [order of work](#order-of-work) saves complete attempts, but that proves nothing about the time before it.
- So each account that existed before step 2 is marked `needs check`. Only the user can clear the mark, after the app has shown the account's resets. A moved account with this mark gets no automatic use on the hub. Automatic use in the app itself works as before, because a missing old attempt is no worse there than today.
- The dashboard and the app show one notice for all accounts with this mark. It leads to one list of their resets, with one answer for all. An account without resets is in the list too. An account only counts once the hub has read its resets, because before that an unread account looks like one without resets.

### Accounts that the hub already has

The app knows these accounts before a move, so it does not offer to move them. It says that the hub has them, and that it removes them from this device. If other accounts are new to the hub, the user chooses only among those.

- The hub sends a mark for each account: a hash of its identity, made with the hub's ID. The app makes the same mark from its own sign-in and compares. No sign-in or API key leaves the device for this.
- An account without a mark on either side counts as new. This is so for Copilot, for an older hub, and for a sign-in that the app cannot read. Read-only devices get no marks.
- The removal is a normal move, with all the rules below. So the hub also gets the history and the open attempts of these accounts, and none of this is lost.

- The hub **always** keeps its own sign-in, as the epic says. The one from the app is deleted. If the hub's sign-in no longer works, the user signs in again through the hub.
- Sometimes the hub cannot know if it has the account, for example when both sides have different API keys of one provider. It then adds a new account, marks it as unsure and uses no resets for it, as after a [sign-in](#when-is-it-the-same-account) where the user is not sure.
- Usage points are merged by window and time.
- Open attempts from both sides stay open. The account takes no new attempt until all of them are finished. Opportunities that one side has handled count as handled. The hub activates the account with the same lock that resets use.
- If the two sides have different ZCode or Cursor sign-ins, the hub keeps its own and tells the user. If the app has an open attempt for the other ZCode sign-in, the account cannot move until that attempt is finished.
- Reset events with the same key are one event. An event with a key replaces one that a sync found for the same pool, if it is the only possible match. All others are kept, and marked as "from this Mac". The history may then show a reset twice, but it loses none.
- The hub decides the account IDs and returns a list of old and new ones. The app uses it to keep its alert switches. The hub changes the IDs inside the saved opportunities too, because today their keys contain the account's ID.

### Accounts that wait

Connecting to a hub moves nothing by itself. Until the user moves the accounts on the Mac or leaves the hub, these accounts **wait**. The Hub page names them and offers the move:

- The app keeps them and their sign-ins, but does not show them, sync them or use their resets. So the Mac does not compete with the hub.
- A sign-in that a provider ends after a long time without use can need a new sign-in later.
- When the app leaves the hub, it shows them again.

### Leaving the hub

This is how it works after a move. The app asks the hub to remove the device, deletes the token and the hub's data, and starts with no accounts. The accounts stay on the hub.
If the hub cannot be reached, the app leaves anyway, and tells the user to remove the device in the dashboard. Leaving is not possible during a move.

## The Mac app

- `:shared` shows the hub's accounts in place of the app's own ones as long as the app is connected. The screens keep their types.
- The hub also decides the time between two syncs. The setting on the Mac changes it for all devices.
- "Add account" and "Sign in again" sign in to the provider on this Mac, and the hub gets the account. When the hub does not allow this, they open its dashboard. It is the same for the ZCode sign-in of a Z.AI account and the Cursor sign-in of a Grok account. For these the hub gives the page, the Mac opens it only on the site of ZCode or Cursor, and the hub finds out by itself when the user is done.
- An account whose provider this version of the app does not know has no row. The panel names the provider and asks for an update of the app.
- The app uses a reset of a hub's account through the hub, with the ticket that belongs to the numbers on the screen. When the resets have changed since, it shows the new ones and asks the user again.
- When the hub gives no answer to such a request, the app sends the same request again. The hub knows the key, so this uses no second reset. An unclear attempt is on the hub, so every device shows it. The user can check it also when no reset is left.
- The app says what automatic use did, from the hub's notices. It starts with the first notice after pairing.
- The user can ask Z.AI for another reset. The hub sends the request.
- The app keeps the last state on disk, without secrets. When the hub is unreachable, it shows these numbers with their age.
- Alerts, the order of windows and the appearance stay on each Mac. Account names, account order, automatic resets and history length belong to the hub.
- `Info.plist` gets `NSLocalNetworkUsageDescription`, which it does not have today. macOS shows this text when it asks the user to allow access to the local network.
- Settings get a **Hub** page: connect, status, version, update and leave.

## The Android app

The Android app shares the pairing, the live state and the resets with the Mac app, through `:hub:client` and `:hub:accounts`. While it is connected, all screens, widgets and notifications show the hub's accounts. This section says what is different on a phone.

### Pairing on a phone

- The dashboard's page for a new device shows the pairing link as a QR code too. The user scans it in **Settings**, then **Headroom Hub**. The scanner is the one of Google Play services, so Headroom needs no access to the camera. Without Play services, the user pastes the link.
- A tap on **Open in Headroom** in the phone's own browser opens the app with the link. Any web page can open such a link. So the app shows the address and asks before it contacts the hub, and the number from the dashboard still has to follow.
- Android 17 asks the user before an app may use the local network. Its question speaks of "nearby devices". Headroom asks for this permission when the user selects **Connect**, not earlier. After a no, the app still tries, because not every address needs the permission. If the hub does not answer then, the app names the permission and opens the right settings.

### Connection and battery

- The app follows the hub's live state only while somebody looks at it. The connection closes five seconds after the app leaves the screen.
- In the background, the normal sync reads the hub's state once. It does not ask the hub to contact the providers.
- The device token is encrypted with a key of the Android Keystore, in a file that no backup contains. A new phone must pair again.

### Sign-ins

- While the phone has a hub, a sign-in on the phone runs on the hub. The hub asks the provider and keeps the tokens. The phone opens the provider's page in its browser and sends the hub the address that the browser returns to.
- The Mac app and the Android app use the same code for this, in `:hub:accounts`.
- The phone sends each step in a request of its own. So a sign-in goes on while the browser covers the app, when the phone does not follow the live state.
- Some providers do not say which account signed in. Then the app asks the user if it is one of the hub's accounts, as on the Mac.
- A hub that does not offer `addAccount` to the device gets no sign-in. The app says so, and nothing is saved on the phone.

### Moving accounts

The phone moves its own accounts to the hub in the same steps as the Mac app, with the same code in `:hub:accounts`. These parts are different on a phone:

- The state of the move is in a file that no backup contains. The app reads it before anything can contact a provider.
- The connection to the hub closes when the user leaves the app. The move does not need that connection, because it sends requests of its own. If Android stops the app, the move continues or is cancelled at the next start.
- A sign-in that is stored but cannot be decrypted stops the move. The app does not treat it as a missing one.
- Widgets that show an account follow it to its new ID.
- An Android backup from before the move can still contain the old sign-ins. After a restore from it, remove these accounts from the phone.

### What the hub needs from the user

- **Moved resets:** after a move, the overview asks the user once to check the spare resets. The banner opens the Hub page with one list of every reset. One answer confirms the accounts in that list, and only these.
- **Unknown accounts:** the overview names the providers that only a newer Headroom can show.
- **Updates:** the Hub page offers a new version of the hub and shows how the update goes. It can also update a hub that is too old for the app. While the hub restarts, its silence is no trouble. A hub with another certificate or another ID still is.

### Limits of the first version

- **Resets:** the Android app never uses a reset by itself, with or without a hub. So the accounts that wait on the phone do not compete with the hub.

## The iOS app

The iOS app does the same as the Android app, with the same shared code. It has its own screens in `iosApp/Headroom/Hub/`. This section says what is different on iOS.

- **Scanning:** the scanner is part of iOS and uses the camera of the app. So Headroom asks for the camera when the user selects **Scan the code**, not earlier. After a no, or on a device that cannot scan, the user pastes the link.
- **Local network:** iOS asks the user when the app first contacts the hub. An app cannot read the answer. It learns about a no only when a connection fails. Then it names the permission and opens the app's settings.
- **Connection:** the app follows the live state until it goes to the background. A background sync reads the hub's state once, when iOS lets it run.
- **Files of this device:** the state of a move and the last state of the hub are in a folder that no backup contains. The token of the hub is in the Keychain, for this device only.
- **Backups:** the Keychain items work only on the device that made them. So a new iPhone gets no old sign-ins from a backup. The same iPhone can get them back from a backup from before the move. Then remove these accounts from the phone.
- **Deleting the app:** iOS keeps the Keychain items of a deleted app. So Headroom is still connected to the hub after the user installs it again on the same device. To end the connection, the user leaves the hub in the app, or removes the device in the dashboard.
- **Widgets:** iOS does not let the app change which accounts a widget shows. So the app gives the widgets a list of the old and new IDs.
- **Resets:** the iOS app never uses a reset by itself, with or without a hub.

## Updates

### Signing keys

Hub releases have their own Ed25519 keys, separate from the Mac app's Sparkle key. If one leaks, the other product stays safe.

| Key | Signs | Where it is |
|---|---|---|
| Release key | The manifest of each hub release | GitHub Actions secret, with a copy in 1Password, like the Sparkle key today |
| Root key | Only the list of release keys that hubs may trust | 1Password only, never on GitHub |

The image or package contains the root key's public half and the first list. A new list has a higher number, and comes with a release. The launcher saves it and never goes back to an older one.
The list decides only about **new** releases. The launcher also saves the SHA-256 of each version that it has accepted, so it can go back to the version before a failed trial, even when that version's key has been removed.
So if the release key leaks, a new list removes it, and no hub needs a new package. A hub that has not received the new list still trusts the old key. An attacker would also need to change the files on GitHub to use this.

Java 21 can check Ed25519 signatures, so the launcher needs no library.

### Release files

The release workflow adds these to the GitHub release that already has the Android and Mac files:

- The server as a ZIP archive.
- A manifest with the version, the build number, the archive's SHA-256 and the oldest launcher that can run it, and the manifest's signature.
- The key list, and its signature.

  Their names start with `headroom-hub-`, for example `headroom-hub-server.zip` and `headroom-hub-release.txt.sig`.

  In the folder that the server gives to the launcher, these files are `server.zip`, `release.txt`, `keys.txt`, and a signature with the ending `.sig` for each text file.
- A container image with the launcher, a Java runtime and the same server.
  [`hub/container`](../../hub/container/compose.yaml) has it.
- An archive for systemd with the same files, a service and an install script, in [`hub/systemd`](../../hub/systemd/install.sh). It uses the Java of the computer.

  [`scripts/package-hub.sh`](../../scripts/package-hub.sh) puts the files together. Somebody who builds from source signs with own keys. [`hub/README.md`](../../hub/README.md) is the guide.

The manifest and the key list are text files, so the launcher can read them without a library:

```text
headroom-hub-release 1
version=1.8.0
build=10
launcher=1
size=73400320
sha256=<64 hexadecimal digits>
```

```text
headroom-hub-keys 1
number=1
key=<a public key, X.509 in Base64>
```

The first line says which kind of file it is, so a signature of one kind is never valid for the other. The launcher refuses a field that is missing, that is there twice, or that it does not know. Only `key` may be there more than once.
Each signature is a file of 64 bytes, as `openssl pkeyutl -sign -rawin` writes it.

The build number is the project's `versionCode`, which grows with each release. The hub compares build numbers, not version names.

The archive has a file `arguments` with the arguments for Java. A new version can change them without a new launcher.

### Between the launcher and the server

The server is its own process. The launcher writes lines to the server's standard input and reads lines from its standard output. The log goes to the standard error. No other process can read or write these lines, and there is no file or port to protect.

| Line | From | Meaning |
|---|---|---|
| `start` | Launcher, first line | Start as usual |
| `trial <random value>` | Launcher, first line | Start in trial mode |
| `tested <random value>` | Server | The trial was successful. Another value ends the trial |
| `open` | Launcher | The version is accepted. Open the port and the gate |
| `update` | Server | A downloaded release is in the folder |
| `refused <reason>` | Launcher | The release is not installed. The server continues |
| `finish` | Launcher | Refuse new changes, finish the running ones, close the database and end |

When the server's input ends, the launcher is gone, and the server finishes too. If the server needs more than five minutes to finish, the launcher ends it. SQLite's own files then show that the database was not closed. In that case the update does not begin, and the old version starts again.

### Installing an update

1. The hub looks for a new manifest once a day, or when the owner asks for it. Then it only says that there is a new version. It installs nothing by itself. An update begins with `POST /update` from a paired device, or on the dashboard's page `/version`. A request cannot name a version or an address.
2. The server downloads the files from the newest GitHub release. It gives the folder its final name only when all files are there. The **launcher** checks the key list, signature, build number and SHA-256. It unpacks the archive into a new folder, and refuses paths that lead out of it. It never creates links.
3. The server refuses all new changes, waits for running provider calls and transactions to end, closes the database and stops. It does not wait for prepared moves. They stay in the database.
4. The launcher copies the closed database, checks the copy, and makes sure that it is stored on the disk. Then it writes `backup ready` with the ID of this update and the copy's SHA-256 to its journal. After that it writes `trial started` and starts the new version in **trial mode**.
5. In trial mode the server upgrades the database, reads the secrets and starts all its parts. The gate to providers is closed, and the port for apps and the dashboard is not open. So nothing outside can rely on data that may be thrown away. The server tests its own API, and reports to the launcher with a random value that the launcher gave it. For this test it listens on a random port of `127.0.0.1`, for a moment. The test reads `/hello` and the first page, with the real certificate.
6. The launcher writes `accepted` to disk, and makes sure that it is stored. Only then does it tell the server to open the port and the gate.

The folder with the download stays there during the update. When a server starts and finds a newer release than itself in it, that release was not installed. The server then says so in the dashboard and in `GET /update`, and deletes the folder.

If the trial fails or takes longer than two minutes, the launcher ends that process, waits until it is gone, restores the copy and starts the old version. If the launcher stops during a trial, the server stops too.
A new launcher waits for that server before it touches any data: it waits until the lock file of the data folder is free. A server that gets the lock checks that its own launcher is still there, before it opens the database. So a server that starts late cannot use data that a new launcher has restored.
After a power failure, the launcher reads its journal:

| Last entry | What the launcher does |
|---|---|
| None, or before `backup ready` | Starts the old version with the current database, which has not changed |
| `backup ready` or `trial started` | Restores the copy of **this** update, and starts the old version |
| `rolled back` | Starts the old version with the current database. Never restores again. It does not try the failed version of an image or package again |
| `accepted` | Starts the new version. Never restores |

To restore, the launcher first deletes the `-wal`, `-shm` and `-journal` files of the trial, because SQLite could apply them to the old data. It then writes the copy to a new file and renames it. A failure in between only makes it start again.
It writes `rolled back` **before** it starts the old server. Without this entry, a later power failure could restore the copy a second time, after the old server has used a reset.

A failure after `accepted` needs a new release or a person. The hub keeps the copy for a person, with a warning that restoring it can lose sign-ins or use a second reset.

### Starting

At each start the launcher checks the stored archive again and unpacks it fresh, so a damaged folder is never used. This does not protect against a server that is already taken over: it has the master key.
If the image or package contains a newer server than the data folder, the launcher installs that one with the same steps. If all available servers are older than the last accepted build, the hub does not start.

The launcher does not update itself. When a release needs a newer launcher, the hub asks for a new image or package. Java and system libraries also need that.

## Tests

The hub's tests run in `./gradlew check`, like all others. A fake provider counts what it receives.

| What | Must hold |
|---|---|
| Two Macs confirm the same reset, or one confirms during automatic use | One reset used, the other request refused |
| Stop the hub at each state of an attempt | No second reset, and no account that stays blocked |
| The provider uses the reset, but the answer is broken | `Unconfirmed`, and no automatic retry |
| 20 other attempts before a retry | The retry has its original target |
| The list of resets changes between sync and send | Automatic use does not take a later reset, except for Z.AI |
| Claude resets with the same expiry, with a restart or a move | One automatic use |
| A first send is uncertain, and the retry is refused | Still `Unconfirmed` |
| The resets cannot be read after a use | No new ticket |
| Clock 29 seconds off, clock that jumps, no `Date` | Nothing sent in the last minute |
| Lost answer to a commit, or commit and abort together | Only one party contacts the provider |
| Two moves or sign-ins of the same subscription | One account |
| Locked Keychain, damaged file, failed delete | The move stops, or continues later. Nothing is lost silently |
| Caller goes away during a token refresh | The new token is saved |
| Power failure at each entry of the update journal, and after a completed rollback | Old data is never restored after contact with a provider, an app or the dashboard |
| A failed trial after the release key was replaced | The old version starts |
| Failed delete after a move, then leaving the hub | The old sign-ins are never used |
| Changed archive, older image with newer data | The hub does not start it |
| Device removed during a sign-in or move | Nothing is saved for it |
| Known test tokens | Not in the database file, logs or API answers |
| Saved messages of every released version | New code reads all of them |
| A database of every version | New code opens it and brings it to the current format |

The certificate check also runs from the Mac app's real network code. CI runs the server's tests on Linux x64. On x64 and arm64 it starts the image, updates it with a newer image, and starts the older image again.

## Order of work

1. **Answer the [open points](#open-points)** with small tests. Done.
2. **Safer resets in the apps:** prepare, save, send, the three clear results, and complete saved attempts. This is shared code, so today's apps get it too. Done.
3. `:hub:protocol`, the server with its database, secrets, certificate, first setup and a basic dashboard. Done.
4. Pairing, leaving, `:hub:client`, and the Hub page in the Mac app. Done.
5. Provider sign-in through the hub, syncing and live state. Done.
6. Resets and automatic use. **From here the owner can use the hub**, with a container built from source.
7. Moving accounts from the Mac app. Done. The owner moved real accounts on 2026-12-29.
8. Packages, signed updates and rollback. Done, but the first release with a hub is still to come.

Before step 7 there was no move. The owner could already use the hub in this way: the owner finishes or closes each open attempt on every Mac. The app shows when nothing is open. The owner then signs in to each account on the hub, and connects every Mac, so that the accounts there [wait](#accounts-that-wait). Only then does the owner turn on automatic use on the hub. A new sign-in does not make a second subscription, so a Mac that is not connected and still uses resets by itself would compete with the hub.
Leaving the hub is part of step 4, because the owner needs it from the first day.
This solves the problem of two Macs that use the same reset, before the most difficult part is built.

The design review of December 2026 had three more ideas that need later steps:

- **The hub's state in the Mac's panel.** Done with step 5. The panel shows the accounts of the hub, and says when the hub does not answer.
- **One link that sets up a new hub and connects the Mac.** This waits for step 8. A user first meets a new hub when there are packages to install.
- **A notice about a new version of the hub.** The dashboard and the Mac app have it. The Mac app asks the hub every six hours. It shows the notice in the panel and on the Hub page of Settings, and can start the update there. While an update runs, a hub that does not answer is no trouble for the first 10 minutes.

Nobody else gets the hub before step 8 is done, because an early hub cannot update itself. It says so with `canUpdate: false`. Only a hub that the launcher runs can update itself.

## Open points

Tests on 2026-12-26 answered all eight open points. The sections above have the results.

For the sign-ins, we used real accounts from a Linux virtual machine. Claude, Codex, Grok and JetBrains AI all accepted the sign-in and a refresh, and the quota could be read before and after the refresh.

Two things are not tested yet:

- **A rented server.** The virtual machine used a home internet connection. A provider could still refuse the address of a data centre. We found no official rule about this, but one user reported that Claude showed a bot check to such a server. The setup guide must say that a hub at home is the tested way.
- **JetBrains AI's old refresh token after a longer time.** We used it again after seconds, not days.
