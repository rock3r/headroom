# /// script
# requires-python = ">=3.10"
# dependencies = ["pyserial>=3.5,<4"]
# ///
"""Provision a Headroom dial over USB, optionally reading Wi-Fi from 1Password."""
import argparse
import getpass
import ipaddress
import json
import re
import subprocess
import sys
import time
from urllib.parse import parse_qs, urlsplit


def op(*args):
    try:
        result = subprocess.run(
            ["op", *args], stdin=subprocess.DEVNULL, capture_output=True,
            encoding="utf-8", timeout=90,
        )
    except (OSError, UnicodeError, subprocess.TimeoutExpired):
        sys.exit("Could not run the 1Password CLI. Check installation and unlock 1Password.")
    if result.returncode:
        sys.exit("1Password could not read the requested item. Check CLI access and Wi-Fi fields.")
    return result.stdout


def router():
    items = json.loads(op("item", "list", "--categories", "Wireless Router", "--format=json"))
    if not items:
        sys.exit("No Wireless Router items available in 1Password.")
    for n, item in enumerate(items, 1):
        print(f"{n}. {item['title']} ({item['vault'].get('name', '1Password')})")
    choice = int(input("Wi-Fi item number: "))
    if not 1 <= choice <= len(items):
        sys.exit("Invalid Wi-Fi selection")
    item = items[choice - 1]
    ref = f"op://{item['vault']['id']}/{item['id']}"
    ssid = op("read", "--no-newline", f"{ref}/network_name")
    password = op("read", "--no-newline", f"{ref}/wireless_password")
    if not 1 <= len(ssid.encode()) <= 32 or not 8 <= len(password.encode()) <= 63:
        sys.exit("Check the network name and wireless network password fields in 1Password.")
    return ssid, password


def addresses(link):
    url = urlsplit("".join(link.split()))
    if (url.scheme, url.netloc, url.path) != ("headroom", "hub", ""):
        raise ValueError("Invalid Hub link")
    fields = parse_qs(url.query, keep_blank_values=True)
    hub_id, = fields.get("id", [])
    if not re.fullmatch("[a-zA-Z0-9-]{1,64}", hub_id) or len(fields.get("at", [])) > 8:
        raise ValueError("Invalid Hub identity")
    pin, = fields.get("cert", [])
    code, = fields.get("code", [])
    if not re.fullmatch("[a-f0-9]{64}", pin) or not re.fullmatch("[a-f0-9]{32}", code):
        raise ValueError("Invalid link")
    hosts = []
    for address in fields.get("at", []):
        host, _, port = address.rpartition(":")
        if not port.isdecimal() or not 1 <= int(port) <= 65535:
            continue
        try:
            ip = ipaddress.IPv4Address(host)
        except ValueError:
            continue
        if not (ip.is_loopback or ip.is_unspecified or ip.is_multicast):
            hosts.append((host, int(port)))
    if not hosts:
        raise ValueError("Need a reachable IPv4 address")
    return hub_id, hosts, pin, code


def exchange(port, command):
    port.reset_input_buffer()
    port.write(b"!" + json.dumps(command, ensure_ascii=False).encode() + b"\n")
    end = time.monotonic() + 55
    while time.monotonic() < end:
        line = port.readline().strip()
        if line in (b"Desk setup digits", b"Desk setup paired", b"Desk setup ok",
                    b"Desk setup failed", b"Desk setup forgotten", b"Desk setup busy"):
            print(line.decode())
            return line.split()[-1]
    raise SystemExit("Dial did not respond to setup")


def wait_for_route(port, route):
    end = time.monotonic() + 70
    while time.monotonic() < end:
        line = port.readline().strip()
        if line == b"Desk Hub " + route.encode():
            print(f"Live state received via {route}")
            return
        if line == b"Desk Hub removed":
            sys.exit("Hub revoked this device")
        if line == b"Desk Hub read-only access required":
            sys.exit("Check read-only access on the dashboard")
    sys.exit(f"No live state via {route}. Check connectivity and Hub settings.")


def travel_test(port, ssid, password):
    def send(command):
        if exchange(port, command) != b"ok":
            sys.exit("Test failed. Power cycle the dial to restore home Wi-Fi.")
    send({"home": True})
    wait_for_route(port, "home")
    try:
        send({"hotspot": True, "ssid": ssid, "password": password})
        wait_for_route(port, "outside")
        send({"wrongSecret": True})
        print("Invalid Cloudflare secret rejected")
        wait_for_route(port, "outside")
    finally:
        send({"home": True})
        wait_for_route(port, "home")


def storage_options(port):
    port.reset_input_buffer()
    port.write(b"!storage\n")
    end = time.monotonic() + 10
    while time.monotonic() < end:
        line = port.readline().strip()
        if line == b"Desk storage encrypted":
            return {}
        if line == b"Desk storage plaintext":
            answer = input(
                "No protected Desk key is configured. Anyone who reads flash could copy "
                "your Wi-Fi password, Hub token and Cloudflare credentials. "
                "Type UNENCRYPTED to accept this risk or press Enter to cancel: "
            )
            if answer != "UNENCRYPTED":
                sys.exit("Pairing cancelled")
            return {"allowPlaintext": True}
        if line == b"Desk storage locked":
            sys.exit("Existing credentials are locked. Check the Desk key slot before pairing.")
        if line == b"Desk storage missing":
            sys.exit("Missing desk_keys partition. Check the board layout.")
    sys.exit("Cannot confirm storage protection. Check the firmware and USB connection.")


def main():
    import serial
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", required=True)
    parser.add_argument("--onepassword", action="store_true",
                        help="Select Wi-Fi credentials from a 1Password Wireless Router item")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--forget", action="store_true")
    group.add_argument("--test-outside", action="store_true",
                       help="On a paired dial, check home, hotspot, invalid secret and recovery")
    args = parser.parse_args()
    if not sys.stdin.isatty():
        sys.exit("Run from an interactive terminal")
    with serial.Serial(args.port, 115200, timeout=.5, write_timeout=3) as port:
        if args.test_outside:
            hotspot = router() if args.onepassword else (
                input("2.4 GHz phone hotspot SSID: "), getpass.getpass("Hotspot password: "))
            travel_test(port, *hotspot)
            return
        if args.forget:
            if exchange(port, {"forget": True}) != b"forgotten":
                sys.exit("Could not clear settings")
            return
        options = storage_options(port)
        wifi = router() if args.onepassword else None
        hub_id, hosts, pin, code = addresses(getpass.getpass("Dashboard pairing link: "))
        for n, (host, number) in enumerate(hosts, 1):
            print(f"{n}. {host}:{number}")
        choice = int(input("Dial-accessible IPv4 address [1]: ") or "1")
        if not 1 <= choice <= len(hosts):
            sys.exit("Invalid selection")
        hosts.insert(0, hosts.pop(choice - 1))
        ssid, password = wifi or (input("2.4 GHz Wi-Fi SSID: "), getpass.getpass("Wi-Fi password: "))
        if not 1 <= len(ssid.encode()) <= 32 or not 8 <= len(password.encode()) <= 63:
            sys.exit("Expected a 1–32 byte SSID and an 8–63 byte Wi-Fi passphrase")
        if exchange(port, dict(id=hub_id, homes=hosts, pin=pin, code=code,
                               ssid=ssid, password=password, **options)) != b"digits":
            sys.exit("Pairing failed")
        digits = getpass.getpass("Six digits on the Hub dashboard: ")
        if not re.fullmatch("[0-9]{6}", digits) or exchange(port, {"number": digits}) != b"paired":
            sys.exit("Pairing not confirmed. Start again with a fresh link.")
        wait_for_route(port, "home")
        print("The dial now connects independently. USB data can be disconnected.")


if __name__ == "__main__":
    try:
        main()
    except ValueError:
        sys.exit("Check the pairing link and LAN IPv4 address")
