# Headroom Desk for ESP32-S3

These application images target the **VIEWE UEDX46460015-MD50ET** with a 466 × 466
CO5300 AMOLED display, 16 MiB flash and octal PSRAM. The demo needs no Hub or Wi-Fi.

1. Check the model, back up your board and confirm that the bootloader uses a
   3 MiB factory application partition starting at `0x10000`. Stop if the layout
   differs or you cannot confirm it. This package replaces the installed application.
   It contains no bootloader or partition table. Do not erase the board.
2. Install [uv](https://docs.astral.sh/uv/) and connect the dial over a USB data cable.
   Run the following in the extracted folder, replacing `PORT` with the dial's
   serial port (for example `COM4` or `/dev/ttyACM0`). Use **desk.bin** for the demo.

   ```sh
   uvx --from esptool==5.7.0 esptool --chip esp32s3 --port PORT write-flash 0x10000 desk.bin
   ```

3. After restart, turn the dial to change accounts and press it to change quota
   windows. In demo mode, hold the screen to preview a refill.

## Live data

Read the [Desk guide](https://github.com/rock3r/headroom/tree/main/desk#credential-storage)
before pairing. Live data requires a compatible Headroom Hub and a separate
`desk_keys` partition. If a protected HMAC_UP key already belongs to Desk, flash
the matching `desk-key0.bin` through `desk-key5.bin` instead of `desk.bin`.
Use the same slot on updates. Never pick an unrelated application's key.
None of these images programs eFuses.

Pair at home with `uv run provision.py --port PORT`. Without a protected Desk key,
setup asks before storing credentials unencrypted. Press Enter to cancel.
