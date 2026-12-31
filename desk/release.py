"""Package application-only images and add their links to GitHub release notes."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

DESK = Path(__file__).resolve().parent
VARIANTS = {"desk.bin": -1, **{f"desk-key{i}.bin": i for i in range(6)}}


def filename(tag):
    if not re.fullmatch(r"v[0-9][0-9A-Za-z.+-]*", tag):
        raise ValueError("Expected a version tag beginning with v")
    return f"headroom-desk-esp32s3-{tag[1:]}.zip"


def package(out, tag, images):
    if images.keys() != VARIANTS.keys() or len(set(images.values())) != len(VARIANTS):
        raise ValueError("Expected seven distinct Desk images")
    for name, data in images.items():
        # ESP image header, ESP32-S3 chip ID and the factory app partition limit.
        if not (24 < len(data) <= 0x300000 and data[0] == 0xE9 and data[12:14] == b"\x09\x00"):
            raise ValueError(f"Unexpected ESP32-S3 image: {name}")
    path = out / filename(tag)
    out.mkdir(parents=True, exist_ok=True)
    with ZipFile(path, "w", compression=ZIP_DEFLATED) as archive:
        for name, data in images.items():
            archive.writestr(name, data)
        archive.write(DESK / "provision.py", "provision.py")
        archive.write(DESK / "INSTALL.md", "README.md")
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    Path(str(path) + ".sha256").write_text(f"{digest}  {path.name}\n")
    return path


def build(tag):
    filename(tag)
    subprocess.run([sys.executable, "atlas.py"], cwd=DESK, check=True)
    images = {}
    with tempfile.TemporaryDirectory() as tmp:
        for name, slot in VARIANTS.items():
            build_dir = Path(tmp) / str(slot)
            env = dict(os.environ, PLATFORMIO_BUILD_DIR=str(build_dir),
                       PLATFORMIO_BUILD_FLAGS=f"-DDESK_KEY_SLOT={slot}")
            subprocess.run([sys.executable, "-m", "platformio", "run", "-e", "dial"],
                           cwd=DESK / "firmware", env=env, check=True)
            images[name] = (build_dir / "dial/firmware.bin").read_bytes()
    return package(DESK / "build/release", tag, images)


def release_notes(repo, tag, body):
    base = f"https://github.com/{repo}"
    url = f"{base}/releases/download/{tag}/{filename(tag)}"
    if f"({url})" in body:
        return body
    guide = f"{base}/blob/{tag}/desk/README.md"
    return body + ("\n\n" if body else "") + (
        "## Headroom Desk\n\n"
        f"[Download ESP32-S3 firmware]({url}) · [SHA-256]({url}.sha256) · "
        f"[Installation guide]({guide})\n\n"
        "For the VIEWE UEDX46460015-MD50ET round display. "
        "Try the demo without PlatformIO or a Hub. Check the board and partition "
        "layout before flashing.\n"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("--notes-for", metavar="OWNER/REPO")
    args = parser.parse_args()
    if args.notes_for:
        sys.stdout.write(release_notes(args.notes_for, args.tag, sys.stdin.read()))
    else:
        print(build(args.tag))
