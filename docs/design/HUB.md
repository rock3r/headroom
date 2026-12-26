# Headroom Hub: design of milestone 1

**Status:** proposal, 2026-12-26. Nothing in this document is built yet.
The product decisions are in the epic, [rock3r/headroom#122](https://github.com/rock3r/headroom/issues/122). This document says how to build its first milestone.

Milestone 1 is a hub on Linux that owns the accounts, reads the quotas and uses the resets, and a Mac app that connects to it over the local network or Tailscale.
Android, iOS, Cloudflare Access and push come later. The protocol must leave room for them.

## Summary

- The hub is a JVM server built with Ktor and Netty. It reuses `:core:model`, `:core:quota`, `:core:auth` and `:core:storage`.
- Apps talk to it with JSON over HTTPS. They get live changes through server-sent events (SSE).
- The hub makes its own certificate. The pairing link carries the certificate's fingerprint, and the app accepts only that certificate. A test on macOS confirmed that this works for IP addresses and `.local` names, but not for other names.
- A reset attempt is written to the database before anything is sent. After a crash, the hub checks an attempt but never sends it again by itself.
- Updates are signed with a new Ed25519 key. A new version contacts no provider until it has proved that it starts, because after that point going back is not safe.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `:hub:protocol` | Kotlin Multiplatform | Message types, version rules, pairing link format. No dependency on `:core` modules |
| `:hub:client` | Kotlin Multiplatform | The app's side: pinned connection, live state, and hub versions of the app's repository, reset provider and sign-in controller |
| `:hub:server` | JVM | The server, dashboard, scheduler and hub database |
| `:hub:launcher` | JVM, no dependencies | Checks, starts and rolls back versions of the server |

The messages are separate types, not the classes of `:core:model` or the database entities. Those can then change without breaking the protocol.

### Changes to existing code

| Where | Change | Why |
|---|---|---|
| `:core:storage` | Add `openHeadroomStorage` for the JVM, with the bundled SQLite | Today the JVM target opens a database only in tests |
| `:core:storage` | Add export and import of an account with its history | Accounts move from an app to the hub |
| `:core:auth` | Split `BrowserSignIn` in two: the part with the PKCE verifier and the code exchange, and the part that listens on `localhost` | The first part runs on the hub, the second in the app |
| `:shared` | Move the rules of `HeadroomAutoResets` that do not concern the screen to common code outside `:shared` | The hub needs them without the app's screen state |
| `:shared` | Let `Headroom` run on either local parts or hub parts | `HeadroomParts` already takes most of these as interfaces. `SignInManager` is still built inside `Headroom`, and must become a part too |

The bundled SQLite library has Linux builds for x64 and arm64. Both need glibc, so the container image cannot use Alpine.

## Protocol

### Version check

`GET /hello` is the first call on every connection. It needs no sign-in.

```json
{
  "product": "headroom-hub",
  "hubId": "7c0e…",
  "hubVersion": "1.7.0",
  "protocol": { "major": 1, "minor": 3 }
}
```

| Hub compared with the app | What the app does |
|---|---|
| Same major version, minor version high enough | Connects |
| Same major version, minor version below what the app needs | Refuses, and offers to update the hub |
| Lower major version | Refuses, and offers to update the hub |
| Higher major version | Refuses, and asks the user to update the app |

A minor version can only add things: new endpoints, new optional fields, new capability names. Both sides ignore what they do not know.
Removing something, or changing what it means, needs a new major version.

**These parts can never change**, because an app must be able to update a hub of any age:

- `GET /hello` and its fields
- `POST /update` and `GET /update`
- The header `Authorization: Bearer <device token>`
- How the app checks the hub's certificate

### Endpoints

All of these need a device token, except `POST /v1/pair`.

| Endpoint | Use |
|---|---|
| `POST /v1/pair` | Exchange a pairing code for a device token |
| `DELETE /v1/device` | Unpair this device |
| `GET /v1/state` | All accounts, with quotas, resets and capabilities |
| `GET /v1/events` | Live changes, as SSE |
| `POST /v1/refresh` | Sync one account or all |
| `GET /v1/accounts/{id}/history` | Usage history of one window |
| `GET /v1/reset-events` | Resets that were used or expired |
| `PATCH`, `DELETE /v1/accounts/{id}` | Rename or remove an account |
| `PUT /v1/accounts/order` | Set the order of the accounts |
| `PUT /v1/accounts/{id}/resets/attempts/{key}` | Use a reset |
| `GET /v1/accounts/{id}/resets/attempts/{key}` | Read what became of an attempt |
| `POST /v1/accounts/{id}/resets/attempts/{key}/check` | Ask the provider about an attempt that is not confirmed |
| `POST /v1/accounts/{id}/resets/ask` | Ask Z.AI for another reset |
| `GET`, `PUT /v1/settings` | Automatic resets, sync interval and history length |
| `POST /v1/sign-ins`, then `/{id}/…` | Sign in to a provider. See [Provider sign-in](#provider-sign-in) |
| `POST /v1/moves`, then `/{id}/…` | Move accounts to the hub. See [Moving accounts](#moving-accounts) |

### Live changes

When an app connects to `/v1/events`, the hub first sends the whole state. After that it sends the new state of an account each time it changes, and the state of each reset attempt.
An app that reconnects gets the whole state again. The hub does not replay old messages, so an app can never apply them in the wrong order or miss one.

The hub sends a comment every 20 seconds. An app that hears nothing for 60 seconds shows the hub as unreachable and connects again.
Unpairing a device closes its stream at once.

Messages that must not be missed, such as "Headroom used a reset", are notices with a growing number. The hub keeps them for 30 days. The app sends the number of the last one it showed, so a Mac that was asleep still gets them.

### Capabilities

The hub sends a list of names for each account, and one for the hub itself.

- **Account:** `refresh`, `useReset`, `askForReset`, `signInAgain`, `rename`, `remove`, `linkZCode`, `linkCursor`
- **Hub:** `addAccount`, `moveAccounts`, `changeSettings`, `updateHub`

A name is in the list when the provider supports it **and** this device may do it. The dashboard sets what each device may do.
The hub checks this again on every request and answers `403` when it is not allowed.

If the hub sends an account of a provider that the app does not know, the app shows its name and asks the user to update Headroom.

## Connection security

### The hub's certificate

At first start the hub makes a P-256 key and a self-signed certificate. The key is stored encrypted, like the other secrets.
The pairing link has the SHA-256 fingerprint of the certificate. The app accepts exactly that certificate and does not check its name or dates.

We tested this on macOS with a small signed app bundle, `URLSession` and no exceptions in `Info.plist`:

| Address | Right fingerprint | Wrong fingerprint |
|---|---|---|
| `127.0.0.1`, `localhost` | Connects | Refused |
| Local network IP address | Connects | Refused |
| `<mac>.local` | Connects | Refused |
| Tailscale IP address (`100.x`) | Connects | Refused |
| Public DNS name that points to `127.0.0.1` | **Refused by macOS** | Refused |

So pairing uses IP addresses and `.local` names for the hub's own certificate.
A full DNS name, such as a Tailscale `ts.net` name, needs a certificate that macOS already trusts. The app then uses the normal check instead of the fingerprint.
The link marks each address as `pinned` or `trusted`. The app never falls back from one to the other.

The same test is still needed on iOS and Android before milestone 2. It is also not yet tested through Ktor's Darwin engine, which has a hook for this check.

### Pairing

1. The user selects **Add device** in the dashboard. The hub makes a random 128-bit code. It works once, for 10 minutes. Only its hash is stored.
2. The dashboard shows a link: `headroom://pair#v=1&hub=<id>&name=<name>&code=<code>&pin=<fingerprint>&at=<addresses>`. It also shows the text to paste.
3. The app shows the hub's name, address and fingerprint, and asks for confirmation. It contacts nothing before that, because any web page can open such a link.
4. The app sends the code and a device name, and gets a device token: 256 random bits. The Mac keeps the token in the Keychain. The hub stores only its hash.

If the answer is lost, the code is spent. The user makes a new one, and removes the unused device in the dashboard.

### Dashboard

The dashboard is a set of pages made on the server, with little JavaScript. It uses the same port and certificate as the API.
A browser warns about the hub's own certificate. The hub prints the fingerprint in its log, so the user can compare it. Users can also supply their own certificate.

- **First setup:** the hub prints a setup code in its log. The user enters it and chooses a password. Without the code nobody can claim the hub.
- The hub refuses first setup from public IP addresses. This is only an extra check. In a container the hub can see the address of the container network instead of the real one, so the code is the real protection.
- **Password:** stored with PBKDF2-HMAC-SHA256, 600,000 rounds. Wrong passwords cause growing delays.
- **Session:** a cookie with `HttpOnly`, `Secure` and `SameSite=Strict`. Requests that change something also need a matching `Origin`.
- The hub accepts only its own addresses in the `Host` header. This stops DNS rebinding attacks.

## Secrets

Each secret is encrypted with AES-256-GCM, a new random nonce each time, and the hub's 256-bit master key. The record's type and ID are part of the check, so an encrypted value cannot be moved to another record.
This covers provider credentials and the certificate's private key.

| Host | Where the master key comes from |
|---|---|
| systemd | `LoadCredentialEncrypted=`. The hub reads the file in `$CREDENTIALS_DIRECTORY` |
| Docker or Podman | A secret file. Compose mounts it at `/run/secrets/<name>` |

The install script runs `systemd-creds encrypt` with its default, `auto`. systemd documents that this uses the TPM2 chip together with a key on the host, or only the host key when there is no TPM2 chip.
`systemd-creds` exists since systemd 250. On older systems the install script stops and explains the choice to the user: upgrade, or use a plain key file that only root can read.

- Without a master key, the hub does not start. It never makes one by itself.
- The hub stores a check value. With the wrong key it stops, and changes nothing.
- When the key is lost, the sign-ins are lost too. The history is not encrypted and stays.
- The hub warns when the key file is in the data folder. It cannot find every bad setup, such as a backup that includes both.
- The kernel's own keyring is not an option in containers. Docker's default security profile blocks it.

Logs never contain tokens, codes, pairing links or account labels. The existing `ResetLogRedaction` rules apply.

## Data

The hub uses two SQLite databases in its data folder:

- `headroom.db`: the existing database, with accounts, snapshots, history and reset events.
- `hub.db`: devices, encrypted credentials, reset attempts, moves, notices and settings.

Two files keep hub tables out of the apps' database. The cost is that one transaction cannot cover both, so each operation that touches both must be safe to repeat.
A lock file stops a second hub process from using the same folder.

The credential table implements the existing `TokenStore` contract. It keeps the last revision number after a delete, because the contract says that revisions only grow.

## Syncing

One scheduler syncs all accounts, at the interval in the hub's settings. The default is the Mac app's default. It follows the Mac app's current rules: it also syncs right after a limit resets, and retries a failed sync once after a short wait.
Many devices that ask for a refresh of the same account share one request to the provider.

## Resets

### An attempt

The app makes the attempt key, as it does today, and sends `PUT …/attempts/{key}` with the pool. The key makes the request safe to repeat: the same key always means the same attempt.

```mermaid
stateDiagram-v2
    [*] --> Accepted: saved to hub.db
    [*] --> Refused: not allowed, or account busy
    Accepted --> Sending: saved before the request
    Sending --> Done: provider answered
    Sending --> Unconfirmed: answer lost, or hub restarted
    Unconfirmed --> Done: check found the answer
    Unconfirmed --> Sending: user tries again, same key
```

- One attempt at a time per account. Other requests get `Refused` with the reason `busy`.
- The hub saves `Sending`, and what the attempt addresses, before it contacts the provider. If it cannot save, it does not send.
- After a restart, each attempt in `Sending` becomes `Unconfirmed`. The hub checks it, and never sends it again by itself.
- While an account has an unconfirmed attempt, the hub starts no new attempt for it.
- Attempts are kept for 90 days.

Three parts of today's app are not enough for the hub, so the hub does not use them as they are:

| Today | Problem on the hub |
|---|---|
| `ResetAttemptMemory` forgets a key after 10 minutes | A later request could use a second reset |
| The files with attempt keys count as empty when they cannot be read | A damaged file would lose the keys without a word |
| Codex's credit and Claude's earlier reset count live only in memory | After a restart, the hub could not tell what an attempt did |

The hub keeps all of this in `hub.db`. For this, `:core:quota` needs a store for the Codex and Claude values, like the ones for Grok and Z.AI.

### Automatic use

Automatic use follows `ResetUsePolicy` and the steps of `HeadroomAutoResets`: sync first, use only the reset that is about to expire, and never send with less than one minute left.
The hub sets a timer for each reset, so it does not depend on an open app. It is off by default.

An automatic attempt has the same states as one from a user. A failure is a notice, so apps can tell the user.
A wrong clock could make the hub use a reset too early or too late. The hub compares its clock with the `Date` header of the provider's answers. When they differ by more than 30 seconds, it stops automatic use and warns.

### In the app

A hub version of `ResetProvider` sends attempts to the hub. The current redeem screens and `RedeemSession` then work without changes.
When the app loses the hub during an attempt, it shows `Unconfirmed`. **Check again** reads the attempt from the hub.
In hub mode the app does not record reset events and does not run automatic use. The hub does both.

## Provider sign-in

Claude, Codex, Grok and JetBrains AI send the browser to `localhost`:

1. The app starts listening on the port that the provider needs. It uses its own built-in list of ports, not values from the hub.
2. The app calls `POST /v1/sign-ins` with the provider and the port.
3. The hub makes the PKCE verifier and the `state` value, and returns the page to open and the `state`.
4. The app opens the page, receives the code, and sends the code and `state` to the hub.
5. The hub checks `state`, exchanges the code and saves the credential. The app then shows the result in the browser.

In the dashboard there is no listener. The browser shows an error page, and the user pastes its address. `BrowserSignIn` already accepts that. Claude can also show a code to paste.
Device codes and API keys work the same way in the app and the dashboard.

A sign-in lasts 10 minutes and belongs to the device that started it. No answer from the hub ever contains a provider token.

**Risk:** providers will see requests from the hub's address, not from the user's device. We do not know if any provider limits that.

## Moving accounts

A provider can replace a refresh token each time it is used. If the app and the hub both use the same sign-in, one of them can lose it. So at each moment only one of them may contact the provider.

1. The user pairs, and the app lists what will move and says that local accounts will be removed.
2. The app saves "moving" with a move ID, stops all syncs, automatic resets and sign-ins, and waits for running ones to end. From here it contacts no provider.
3. It sends the accounts, credentials, history, reset events and open reset attempts.
4. The hub saves everything, but does not use it yet. It answers with what it has for each account.
5. The app compares that with what it sent, and calls `POST /v1/moves/{id}/commit`.
6. The hub starts to use the accounts. The app deletes its local credentials and accounts, and switches to the hub.

If the app stops before step 5, nothing has changed, and the user can cancel or go on. If it stops after step 5, it asks the hub for the state of the move when it starts again. It does not contact a provider until it knows.
When the hub cannot be reached at that moment, the app waits and says so. The user can still leave the hub and sign in again.

### Accounts that the hub already has

| Case | What happens |
|---|---|
| The provider's account ID is the same | The hub keeps its own sign-in and merges the history. If its sign-in has expired, it uses the one from the app |
| Both use the same API key | The same |
| No ID to compare, such as Copilot | The app asks the user if it is the same account |
| No match | A new account, with the same ID as in the app |

- Usage points are merged by account, window and time. The hub then applies its history length.
- Reset events with an attempt key are merged by key. Events that a sync found have no key. The hub treats two as one when the pool and type are the same and the expiry differs by less than a minute.
- The app's alert switches use the account's ID. When the ID changes, the app changes its switches to match.

### Leaving the hub

The app removes the hub's data and its device token, and starts with no accounts. Accounts stay on the hub. Credentials never go from the hub to an app.

## The Mac app

- `Headroom` gets a hub version of its parts from `:hub:client`. The screens keep using the same types.
- The app keeps the last state from the hub on disk, without secrets. When the hub is unreachable, it shows these numbers with their age, as it does today for an account that cannot sync.
- Alerts, sort order of windows and appearance stay on each Mac. Account names, account order, automatic resets and history length belong to the hub.
- Settings get a **Hub** page: connect, status, version, update and leave.

## Updates

### Signing key

Hub releases are signed with a **new Ed25519 key**, not with the Mac app's Sparkle key. If one key leaks, the other product stays safe.

- The private key is a GitHub Actions secret, `HEADROOM_HUB_UPDATE_PRIVATE_KEY`, with a copy in 1Password. This is how the Sparkle key is kept today.
- A second key is a spare. Its private half is only in 1Password, never on GitHub. Every hub trusts both public keys. If the first key is lost or leaked, the spare can sign a release that replaces it.

Java 21 can check Ed25519 signatures, so the launcher needs no library for this.

### Release files

The release workflow adds these to the GitHub release that already has the Android and Mac files. The hub has the same version number as the apps.

- `headroom-hub-<version>.tar.gz`: the server.
- `hub-manifest.json`: version, protocol version, SHA-256 of the archive, and the oldest launcher that can run it.
- `hub-manifest.json.sig`: the signature of the manifest.
- A container image with the launcher, a Java runtime and the same version of the server.

### Installing an update

1. The hub looks for a new manifest once a day, or when a device calls `POST /update`. That call can only ask for the newest release. It cannot name a version or an address.
2. The hub checks the signature, that the version is higher than the current one, and the archive's SHA-256. It then unpacks the archive into the data folder.
3. It waits until no reset attempt and no token refresh is running, and stops.
4. The launcher checks the signature again, copies both databases, and starts the new version in **trial mode**.
5. In trial mode the server upgrades the databases, reads the secrets and answers `/hello`. It contacts no provider and refuses all changes.
6. If that works within two minutes, the launcher saves "accepted" and tells the server to start normal work. If not, it restores the copies and starts the old version.

After "accepted" there is no automatic return to the old version. By then the hub may have received new refresh tokens or used a reset. The old copy does not know about these, so restoring it could lose sign-ins or use a second reset.

The launcher is part of the package or image and does not update itself. When a release needs a newer launcher, the hub says that the package or image must be updated.
Updates of Java and system libraries also need a new image or package.

## Tests

| What | How |
|---|---|
| Protocol | Saved JSON of every released version. New code must read all of them |
| Resets | Stop the hub at each state of an attempt, start it again, and count what a fake provider received. It must never be more than one use per key |
| Moving | Stop the app or the hub after each step. Only one of them may contact the fake provider |
| Updates | A wrong signature, an older version, a version that does not start, and a stop at each step |
| Secrets | Search the databases, logs and API answers for known test tokens |
| Certificate | Connect with the right and the wrong fingerprint, from the Mac app's real network code |
| Linux | Run the server's tests on Linux x64 in CI, and start the image on x64 and arm64 |

The hub's server tests run in `./gradlew check`, like all others.

## Order of work

Each step is one pull request, or a few small ones.

1. `:hub:protocol`, with the version rules.
2. JVM storage, secrets, and a server with a certificate, `/hello` and first setup.
3. Pairing, `:hub:client`, and the Hub page in the Mac app.
4. Syncing, state and live changes. The Mac app shows accounts from the hub.
5. Moving accounts and leaving the hub.
6. Resets and automatic use.
7. Packages: container image and systemd unit.
8. Provider sign-in, and the rest of the dashboard.
9. Signed updates.

After step 7 the hub is useful: it owns moved accounts and is the only one that uses resets.
Steps 8 and 9 are needed before we tell other people to use it. `/update` is in the protocol from step 1, so an early hub can say that it cannot update itself.

## Open points

1. Does the pinned connection work through Ktor's Darwin engine, including SSE? Test this first in step 3.
2. Do providers accept sign-ins and refreshes from a server's address? Test this with real accounts in step 8.
3. Can a systemd service without root read an encrypted credential? The systemd pages we read do not say. Test this in step 7.
4. When the first signing key leaks, how do hubs learn to stop trusting it? The spare key can sign a release without it, but hubs that have not updated still accept the leaked key.
