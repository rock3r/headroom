# Headroom Desk

Headroom Desk is an experimental ESP32-S3 client for a round 466 × 466 AMOLED display.
[Install the prebuilt firmware](#install-the-prebuilt-firmware) to try the demo. Live quotas require a
[prepared board](#credential-storage) and a Hub that supports read-only devices.
The expressive face shows remaining quota using 100 rounded ticks, a large percentage and a window pill.
Turn the knob or swipe sideways to change account. Press, tap or swipe vertically to change window.
In demo mode, hold the touchscreen for 850 ms to preview a refill.

A routine refresh animates only three dots beside the countdown while the selected account
reports `isRefreshing`. The rest of the face stays still when values are unchanged. A fresh
reading that increases the visible quota after its deadline rolls over or a reset attempt is
used triggers a refill and a single burst of confetti. First connection, duplicate readings
and the countdown reaching zero alone do not qualify. Updates don't wake the display.

| Session | Weekly quota | Reset |
|---|---|---|
| ![Claude session with a refresh in progress](../docs/screenshots/desk/dial-1.png) | ![Codex weekly quota](../docs/screenshots/desk/dial-2.png) | ![Refilled quota with confetti](../docs/screenshots/desk/dial-3.png) |

## Install the prebuilt firmware

For the **VIEWE UEDX46460015-MD50ET**, download `headroom-desk-esp32s3-<version>.zip`
and its `.sha256` file from a [GitHub release](https://github.com/rock3r/headroom/releases)
that includes Headroom Desk. Older releases have no dial firmware.
Verify the download from the folder containing both files, replacing `<version>` with
the release number without the leading `v`.

```sh
shasum -a 256 -c headroom-desk-esp32s3-<version>.zip.sha256
```

Extract the ZIP and follow its [flashing instructions](INSTALL.md). The demo uses
`desk.bin` and needs neither PlatformIO nor a Hub. For encrypted pairing, read
[Credential storage](#credential-storage) first and select the image for your Desk key.
The ZIP contains application images only. Check your board layout before flashing.

## Connect to Headroom Hub

The ESP32 connects directly to [Headroom Hub](../hub/README.md) over 2.4 GHz Wi-Fi.
USB data is used once for provisioning. After pairing, any suitable USB power supply works.
The dial starts in demo mode until configured. Pair at home. If upgrading from the old
single-address firmware, pair again because the old configuration did not retain the Hub ID.
Revoke any obsolete dashboard entry.

Check [credential storage](#credential-storage) before pairing. Run setup on the computer connected to the dial by USB. In the extracted ZIP,
replace `desk/provision.py` with `provision.py` in the commands below. Add `--onepassword` to the
pairing or hotspot command to select a Wireless Router item in a local terminal.
The helper reads only its network name and wireless password fields through private
subprocess pipes. It does not print the values or put them in command arguments.
The Hub pairing link and six digits still come from the dashboard. This option
does not change storage on the dial.

1. Open a fresh pairing link on the Hub dashboard. Make sure the link includes a LAN IPv4
   address reachable from the dial. Reserve that address in DHCP if possible.
2. Connect the dial over a trusted USB cable. Set `PORT` to its serial device and run
   `uv run desk/provision.py --port "$PORT"` from the repository root.
3. Paste the link into the hidden prompt, pick the address, then enter the SSID and
   Wi-Fi passphrase. The ESP32 pins the dashboard certificate's SHA-256 fingerprint
   before posting the pairing code to `/v1/pair`. Pairing always requests read-only access.
   The selected address comes first on reconnect, followed by the other IPv4 addresses in
   the pairing link (up to eight total).
4. Type the dashboard's six digits into the terminal. The dial confirms them at
   `/v1/device/number` and saves the configuration after `/v1/device` confirms read-only
   access. The utility waits for a live home reading before it exits.
   The dial connects to `/v1/events` on its own and reconnects after power loss.

The dial receives the Hub’s live account state in RAM. The display uses the provider name
and quota window label. It omits account nicknames, email fields and raw account IDs.
Anyone who can see the screen can see the provider, quota and countdown. USB diagnostics
include connection status, row counts, selection indices and timings.

## Credential storage

Use a trusted USB cable and computer. The setup messages carry the Wi-Fi passphrase and
pairing code in clear text. The device token stays on the dial. Both storage modes require
the dedicated `desk_keys` NVS partition (24 KiB at `0x310000` on the tested board).
The Wi-Fi driver uses RAM storage. Neither the firmware nor the helper programs eFuses.

**Encrypted storage is recommended.** Use a key provisioned specifically for Desk.
If some or all slots are occupied, leave keys for other applications alone. For example,
if your board already has a Desk HMAC_UP key in slot 3, flash `desk-key3.bin` from the ZIP
or build from the repository root with

```sh
PLATFORMIO_BUILD_FLAGS=-DDESK_KEY_SLOT=3 make -C desk firmware
```

Choose the same slot (0–5) for every update. The firmware checks read and write protection
and the purpose lock. It derives a key with the S3 HMAC peripheral and seals the credentials
with AES-256-GCM. This protects a flash dump. On a board without Secure Boot, replacement
firmware can still use the peripheral. Programming a new eFuse key is irreversible.

The default build only tries slot 0 to authenticate an existing encrypted Desk record.
For a fresh pairing it assumes no key belongs to Desk. Send `!storage` and a newline over
USB at 115200 baud to check the mode. A missing partition or locked record blocks setup.
If protection modes conflict, restore the original build or unlink before switching.

**Without a usable key**, setup stops unless you type `UNENCRYPTED` before entering
credentials. Anyone who reads flash can then copy the Wi-Fi password, Hub token and
any current or future Cloudflare credentials. This choice applies to stored credentials
only. HTTPS checks and read-only pairing stay in force. Press Enter to cancel.
Clearing NVS does not guarantee erasure of old flash pages. Rotate previously exposed
credentials when moving to encrypted storage.

To unlink, revoke the device in the Hub dashboard and run
`uv run desk/provision.py --port "$PORT" --forget` to clear the local settings and reboot.
Use a fresh pairing link to change Wi-Fi networks, Hub address or certificate.

The network task runs separately from drawing. It accepts up to 48 windows with short ASCII
labels and a maximum event line of 128 KiB. It uses public NTP for the countdown. If the
clock is unavailable the dial shows **Syncing clock** where a countdown would go.
After 50 seconds without data or heartbeats, **Hub offline** appears above the last reading.
In demo mode send `!test` followed by a newline at 115200 baud to check the HTTP chunk
decoder and event parser with a fragmented fixture. This test does not use Wi-Fi or TLS.

## Outside access

Every reconnect starts with the home addresses and a shared 1.5 second budget. The dial
checks the pinned Hub's `/v1/device` and replaces cached outside credentials when changed.
A missing or null `outside` clears the cache. With outside access disabled, retries stay
on the LAN. If an address changes, reconnect at home to pick up the new public settings.

For a public connection the dial waits for SNTP, then verifies the configured hostname on
port 443 using SNI and the ESP-IDF CA bundle. It sends Cloudflare Access headers only there.
It checks read-only access before opening the event stream. Redirects and cookies are ignored.
Only a 401 with the paired `Headroom-Hub` ID removes the saved pairing. Reconnects back off
from one second to a minute and start with home again.

### Test with a phone hotspot

Enable outside access on the Hub and turn on a 2.4 GHz phone hotspot with cellular data.
Leave home Wi-Fi running. From a trusted terminal, with the paired dial connected over USB, run

```sh
uv run desk/provision.py --port "$PORT" --test-outside
```

The test confirms live home data, switches the dial to the hotspot, confirms live outside
data, then makes one request with an invalid client secret in RAM. It expects a denial or
redirect and checks that the original credentials still work. Finally it switches back to
home Wi-Fi and waits for another live state. The hotspot credentials are temporary. If the
test is interrupted, power-cycle the dial to return home. The command does not print tokens.

## Development

Use C++17, pkg-config, FreeType, SDL3, Python 3.10+ and Pillow. The Hub tests use uv and PlatformIO to install ArduinoJson. Use FFmpeg for videos.
The font atlas uses the app's Google Sans Flex. From the repository root run

```sh
make -C desk check
make -C desk run
make -C desk motion
make -C desk screenshots
```

`make -C desk screenshots` captures the three demo frames used in the READMEs.
`motion.mp4` previews the firmware renderer at 60 FPS with compressed idle time.
The 600-frame replay checks dirty updates against the framebuffer and verifies the refresh
dots stay within 13 × 3 pixels. The host Hub tests cover ordering, refresh status, reset detection and the 48-window limit.
The older glass study remains available through `make -C desk movie` and `sim --stats`.

| Input | Effect |
| --- | --- |
| Wheel, horizontal drag, left/right | Change provider |
| Click, space, vertical drag, up/down | Switch between session and week. Each provider remembers the last selection. |
| 0 / N | Exhausted / missing reading |
| R | Simulate a refill to 100% |
| M / Esc | Toggle reduced motion / exit |

## ESP32-S3 prototype

Run `make -C desk firmware` from the repository root with the desktop dependencies and uv.
The S3 streams dirty 16 × 16 RGB565 tiles from PSRAM through alternating DMA buffers.
Panel wiring follows the
[VIEWE MD50ET board configuration](https://github.com/VIEWESMART/UEDX46460015-MD50ESP32-1.5inch-Touch-Knob-Display/blob/main/Libraries/ESP32_Display_Panel/src/board/supported/viewe/BOARD_VIEWE_UEDX46460015_MD50ET.h)
and [vendor BSP](https://components.espressif.com/components/viewesmart/bsp_knob_15_md50et).
After one minute, a dim torus knot replaces all static content at 25 FPS. After ten minutes total idle time,
the display clears to black at brightness zero. The first interaction wakes it without advancing the selection.
These defaults reduce static exposure. No panel lifetime claim is implied.

The tested unit has a 3 MiB factory app at 0x10000. Check identity, partition layout and
backup before flashing. For that layout use only the application binary at that offset.
Avoid generic PlatformIO upload, which can replace the vendor bootloader and partition table.
From desk/ with PORT set to the confirmed S3 serial device, the application-only command is
`uvx --from esptool==5.7.0 esptool --chip esp32s3 --port "$PORT" write-flash 0x10000 firmware/.pio/build/dial/firmware.bin`.
For rollback on the same board extract the original app with
`dd if=factory.bin of=original-app.bin bs=65536 skip=1 count=48` from the verified private backup
and use that binary at the same offset. Keep backups outside Git.

## USB diagnostics and timing

Send a single lowercase character over USB serial at 115200 baud.

| Key | Action |
| --- | --- |
| b | Benchmark 100 provider frames then 100 window frames in demo mode |
| n / p | Time a next or previous provider switch on a live, awake dial |
| u / d | Time a next or previous quota window on a live, awake dial |
| r | Simulate a reset in demo mode |
| t | Print touch ID and counters |
| s / z / w | Enter the screensaver, blank the OLED or wake it |

Wait for `Desk switch` before sending another timing command. An unchanged
selection reports `unchanged`. Otherwise the fields are gesture (1–4 for
n/p/u/d), Wi-Fi connected (0/1), feed size, selected index, elapsed µs and
20 frame work times in µs including panel transfers. Elapsed time spans 20
complete frame intervals, so FPS is 20,000,000 divided by elapsed µs.

On a provider change, the old arc retracts to its origin and the new arc grows from there.
The icon, pill, page marker, percentage accent and lit ticks switch together. The number
wipe holds its position for the colour change and catches up on the next frame.

All 100 ticks stay the same length as the arc fills and empties. Only their colour changes.
With Wi-Fi on and live Hub updates, the USB timing commands measured the following
on the test board. These figures include frame pacing and measure firmware throughput,
not the panel's physical refresh rate.

| Workload | FPS | P95 work | Peak work | Frames over 16.67 ms |
| --- | ---: | ---: | ---: | ---: |
| Provider | 59.85 | 11.71 ms | 14.38 ms | 0/440 |
| Window | 59.86 | 11.37 ms | 14.11 ms | 0/480 |

The S3 reported these timings at 40 MHz QSPI with Wi-Fi off, using the demo readings.
Each reported batch covers 100 frames. Peak includes the final panel transfer.

| Workload | Approx. FPS | Batch P95 work | Peak work | Frames over 16.67 ms |
| --- | ---: | ---: | ---: | ---: |
| Provider | 60.45 | 10.26 ms | 12.10 ms | 0/100 |
| Window | 60.48 | 11.07 ms | 11.81 ms | 0/100 |
| Demo refill | 60.28 | 7.33 ms | 9.05 ms | 0/100 |

Work includes polling, drawing, packing and waiting for the final transfer. FPS spans the first
frame start through the final transfer, excluding the last pacing delay, so reported values
can slightly exceed 60. These measurements do not measure scanout, tearing, real touch latency
or performance with live Hub traffic. Full-screen idle entry and wake exceed one frame budget.
The controller responded at 0x15 with ID 0xB7. Check physical gesture directions with the counters.
