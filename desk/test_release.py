import hashlib
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from release import package, release_notes


class ReleaseTest(unittest.TestCase):
    def test_only_application_images_and_setup_files_ship(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            (out / "private.bin").write_bytes(b"fixture")
            images = {"desk.bin": image(0)}
            for slot in range(6):
                images[f"desk-key{slot}.bin"] = image(slot + 1)
            archive = package(out, "v1.2.3", images)
            self.assertEqual(archive.name, "headroom-desk-esp32s3-1.2.3.zip")
            with ZipFile(archive) as z:
                self.assertEqual(set(z.namelist()), {*images, "provision.py", "README.md"})
                for name, data in images.items():
                    self.assertEqual(z.read(name), data)
            digest = hashlib.sha256(archive.read_bytes()).hexdigest()
            self.assertEqual(Path(str(archive) + ".sha256").read_text(),
                             f"{digest}  {archive.name}\n")

    def test_reject_incomplete_duplicate_or_wrong_chip_images(self):
        with tempfile.TemporaryDirectory() as tmp:
            images = {f"desk-key{i}.bin": image(i) for i in range(6)}
            for extra in ({}, {"desk.bin": image(1)}, {"desk.bin": image(7, chip=0)},
                          {"desk.bin": image(8) + bytes(0x300000)}, {"desk.bin": b""}):
                with self.assertRaises(ValueError):
                    package(Path(tmp), "v1.2.3", images | extra)
            self.assertFalse(list(Path(tmp).iterdir()))

    def test_release_links_keep_existing_notes_and_do_not_duplicate_on_retry(self):
        for body in ("", "Handwritten notes", "## What's Changed\n\n- Generated"):
            notes = release_notes("owner/repo", "v1.2.3", body)
            self.assertTrue(notes.startswith(body))
            url = "https://github.com/owner/repo/releases/download/v1.2.3/headroom-desk-esp32s3-1.2.3.zip"
            self.assertIn(f"({url})", notes)
            self.assertIn(f"({url}.sha256)", notes)
            self.assertIn("/blob/v1.2.3/desk/README.md", notes)
            self.assertEqual(release_notes("owner/repo", "v1.2.3", notes), notes)


def image(marker, chip=9):
    header = bytearray(24)
    header[0] = 0xE9
    header[12] = chip
    return bytes(header) + bytes([marker]) * 64
