# Headroom Hub

Headroom Hub is a server for your own network. It keeps the sign-ins, reads the quotas and uses spare resets, and your devices show the result. [docs/design/HUB.md](../docs/design/HUB.md) has the whole design.

**There is no released hub yet.** You can build one from source and try it. It cannot download updates yet. Only the Mac app can connect to it, and only a debug build has the Hub page. See [macosApp/README.md](../macosApp/README.md).

## Build the container image

You need Docker, JDK 21 and the Android SDK, as for the apps. The computer that builds the image can be another one than the computer that runs it.

```bash
scripts/package-hub.sh
```

```bash
docker build -t headroom-hub -f hub/container/Dockerfile hub/build/package
```

The first command makes your own signing keys in `hub/own-keys`, and signs the hub with them. **Keep this folder.** Your hub accepts new versions only with these keys. Nobody else needs them.

If the other computer has another kind of processor, add `--platform linux/amd64` or `--platform linux/arm64`. This copies the image to it:

```bash
docker save headroom-hub | ssh YOUR_SERVER docker load
```

## Run it

1. Make a folder on the computer that runs the hub, and put [`compose.yaml`](container/compose.yaml) in it. Do the next steps in this folder.
2. Make the folders for the data and the key. Only your own user may open them:

   ```bash
   mkdir -m 700 data key
   ```

3. Make the master key. The hub encrypts all sign-ins with it:

   ```bash
   (umask 077; openssl rand -base64 32 > key/headroom-hub-key)
   ```

4. Make a file with the name `.env`:

   ```text
   HUB_IMAGE=headroom-hub
   HUB_ADDRESS=192.168.1.20
   HUB_USER=1000:1000
   ```

   `HUB_IMAGE` is the image that you built. `HUB_ADDRESS` is the address of this computer in your network. The hub answers only there. `HUB_USER` is your own user and group. `id -u` and `id -g` show them. If you also open the hub with a name, add it, for example `HUB_NAMES=hub.local`.
5. Start the hub and read its log:

   ```bash
   docker compose up -d && docker compose logs
   ```

6. Open the link in the log that has your address. The browser warns about the certificate, because the hub made it itself. Compare its SHA-256 fingerprint with the one in the log. Then choose a password.

The log also has an address that starts with `172.`. It works only inside Docker.

## Install a newer version

Build the image again, with a higher build number than before:

```bash
scripts/package-hub.sh --build 1001
```

Then run the `docker build` command again, and `docker compose up -d` where the hub runs. The hub first copies its database and tries the new version. If that does not work, it goes back to the old version. The log says what it did.

Without `--build`, the hub has the build number of the Android app. The hub ignores an image whose number is not higher than its own.

The page **Version** of the dashboard looks for the official releases. Your hub refuses them, because other keys sign them.

## Turn on automatic use

First turn off automatic use in each Headroom app that is not connected to the hub, on every device. Otherwise the app and the hub can each use a reset. Then open **Settings** in the hub's dashboard.

For Z.AI, first select **Sign in to ZCode** at the account, in the dashboard or in the Mac app. Z.AI shows its resets only there.

## Keep it safe

- **Do not forward port 8750 from your router.** The hub is for your own network.
- **Keep a copy of the key in another place, not with the backup of `data`.** Somebody who has both can read your sign-ins. Without the key, the sign-ins are lost, and you sign in to each account again.
- **The key is on the same disk as the data.** A stolen disk therefore gives access to your accounts, unless the disk is encrypted.
- To make a backup, stop the hub with `docker compose stop` and copy the `data` folder.

## If you forget the password

```bash
docker compose exec hub touch /data/reset-password
```

Then open the hub's sign-in page, choose **Forgot password?**, and take the new link from the log.
