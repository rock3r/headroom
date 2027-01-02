# Headroom Hub

Headroom Hub is a server for your own network. It keeps the sign-ins, reads the quotas and uses spare resets, and your devices show the result. [docs/design/HUB.md](../docs/design/HUB.md) has the whole design.

The Mac, Android and iPhone apps can connect to a hub from version 1.8.0. Older versions have no Hub page.

**Headroom 1.8.0 has the first official hub.** To use it, skip the next section:

- With Docker, start at [Run it](#run-it) and leave the line `HUB_IMAGE` out of the `.env` file. Docker then downloads `ghcr.io/rock3r/headroom-hub`.
- Without a container, download `headroom-hub-linux.tar.gz` from the [latest release](https://github.com/rock3r/headroom/releases/latest), and start at step 2 of [Or run it without a container](#or-run-it-without-a-container).

You can also build your own, as the next section explains.

### Headroom Desk

[Headroom Desk](../desk/README.md) is a read-only ESP32-S3 quota dial. On your home network,
add a device in the dashboard and copy the pairing link into the
[USB setup helper](../desk/README.md#connect-to-headroom-hub). The dial needs a reachable
IPv4 address for the Hub and 2.4 GHz Wi-Fi. Once paired, it receives live readings directly
over HTTPS. Provider sign-ins stay on the Hub. Keep the device read-only in the dashboard.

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

## Or run it without a container

This needs Linux with systemd 250 and Java 21, or newer, for example Debian 13 or Ubuntu 24.04. Alpine Linux does not work.

1. Copy `hub/build/headroom-hub-linux.tar.gz` to the computer that runs the hub. `scripts/package-hub.sh` makes it.
2. Install the hub:

   ```bash
   tar -xzf headroom-hub-linux.tar.gz && sudo ./headroom-hub/install.sh
   ```

   The script makes the master key and encrypts it for this computer. It uses the security chip, TPM2, if there is one.
3. Save the key in a password manager. The script shows the command that prints it.
4. Open the link in the log, as in step 6 above:

   ```bash
   sudo journalctl -u headroom-hub
   ```

The hub runs as its own user without extra rights. Its data is in `/var/lib/headroom-hub`. If you open the hub with a name, put a line such as `HEADROOM_HUB_ADDRESSES=hub.local` in `/etc/headroom-hub/settings.env`. Then run `sudo systemctl restart headroom-hub`.

A `.local` name can stop working while the hub still answers at its IP address. Look for "Hostname conflict" in `sudo journalctl -u systemd-resolved`. Some routers repeat the announcements of the network, and `systemd-resolved` then takes its own name for the name of another computer and picks a new one. In our test, Avahi did not have this problem. To use it, install `avahi-daemon` and set `MulticastDNS=no` for `systemd-resolved`.

To install a newer version, do steps 1 and 2 again with a package that has a higher build number. To choose a new password, use `sudo touch /var/lib/headroom-hub/reset-password`.

## Install a newer version

With the official image, run `docker compose pull`, then `docker compose up -d`. Without a container, download the new `headroom-hub-linux.tar.gz` and run `install.sh` again.

If you build the hub yourself, build the image again, with a higher build number than before:

```bash
scripts/package-hub.sh --build 1001
```

Then run the `docker build` command again, and `docker compose up -d` where the hub runs. The hub first copies its database and tries the new version. If that does not work, it goes back to the old version. The log says what it did.

Without `--build`, the hub has the build number of the Android app. The hub ignores an image whose number is not higher than its own.

The page **Version** of the dashboard looks for the official releases. A hub that you built yourself refuses them, because other keys sign them.

## Turn on automatic use

First turn off automatic use in each Headroom app that is not connected to the hub, on every device. Otherwise the app and the hub can each use a reset. Then open **Settings** in the hub's dashboard.

For Z.AI, first select **Sign in to ZCode** at the account, in the dashboard or in the Mac app. Z.AI shows its resets only there.

## Keep it safe

- **Do not forward port 8750 from your router.** The hub is for your own network. To use it from other networks, read [Use your hub away from home](../docs/HUB-AWAY-FROM-HOME.md).
- **Make a small display read-only.** Select **Access** next to it in the dashboard. It then shows your limits, but it cannot use a reset or change anything. If you lose it, select **Remove**.
- **Keep a copy of the key in another place, not with the backup of `data`.** Somebody who has both can read your sign-ins. Without the key, the sign-ins are lost, and you sign in to each account again.
- **With a container, the key is on the same disk as the data.** The same is true for systemd without TPM2. A stolen disk therefore gives access to your accounts, unless the disk is encrypted.
- To make a backup, stop the hub with `docker compose stop` and copy the `data` folder. Without a container, use `sudo systemctl stop headroom-hub` and copy `/var/lib/private/headroom-hub`.

## If you forget the password

```bash
docker compose exec hub touch /data/reset-password
```

Then open the hub's sign-in page, choose **Forgot password?**, and take the new link from the log.
