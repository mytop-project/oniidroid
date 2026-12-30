import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("pins", Path(__file__).with_name("fetch-carabiner-review.py"))
pins = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pins)


class RepositoryPackageTests(unittest.TestCase):
    def setUp(self):
        self.old_pins = pins.PINS.copy()
        self.old_key_sha = pins.KEY_SHA
        self.package = b"synthetic apk"
        self.key = b"synthetic key"
        pins.PINS["3.23", "arm64-v8a"] = ("aarch64", hashlib.sha256(self.package).hexdigest())
        pins.KEY_SHA = hashlib.sha256(self.key).hexdigest()
        self.manifest = pins.manifest_for("3.23", "arm64-v8a")
        self.snapshot = f"unstable/snapshots/{self.manifest['source']}/"
        self.lane = self.snapshot + "v3.23/aarch64/"
        self.files = {self.lane + "carabiner-provenance.json": json.dumps(self.manifest).encode(),
                      self.lane + self.manifest["package"]: self.package,
                      self.snapshot + pins.KEY: self.key}

    def tearDown(self):
        pins.PINS = self.old_pins
        pins.KEY_SHA = self.old_key_sha

    def test_exact_repository_package_is_embedded(self):
        with tempfile.TemporaryDirectory() as tmp:
            dest = Path(tmp)
            pins.embed(self.files.__getitem__, "3.23", "arm64-v8a", dest)
            out = dest / "3.23" / "arm64-v8a"
            self.assertEqual(self.manifest, json.loads((out / "manifest.json").read_text()))
            self.assertEqual(self.package, (out / self.manifest["package"]).read_bytes())
            self.assertEqual(self.key, (out / pins.KEY).read_bytes())

    def test_wrong_provenance_and_tampered_package_or_key_fail_before_writing(self):
        cases = ({self.lane + "carabiner-provenance.json": json.dumps(dict(self.manifest, source="wrong")).encode()},
                 {self.lane + self.manifest["package"]: b"wrong"},
                 {self.snapshot + pins.KEY: b"wrong"})
        for change in cases:
            with self.subTest(change=change), tempfile.TemporaryDirectory() as tmp:
                dest = Path(tmp)
                with self.assertRaises(ValueError):
                    pins.embed((self.files | change).__getitem__, "3.23", "arm64-v8a", dest)
                self.assertFalse(list(dest.rglob("*")))


class DebianPackageTests(unittest.TestCase):
    def test_exact_raw_debian_snapshot_and_tampering(self):
        previous = pins.DEBIAN_PINS.copy()
        raw = b"synthetic debian package"
        try:
            pins.DEBIAN_PINS["arm64-v8a"] = ("arm64", pins.sha(raw))
            expected = pins.debian_manifest_for("arm64-v8a")
            lane = f"unstable/snapshots/{expected['source']}/arm64/"
            files = {lane + "manifest.json": json.dumps(expected).encode(),
                     lane + expected["package"]: raw}
            with tempfile.TemporaryDirectory() as tmp:
                out = Path(tmp)
                pins.embed_debian(files.__getitem__, "arm64-v8a", out)
                directory = out / "debian13" / "arm64-v8a"
                self.assertEqual(raw, (directory / expected["package"]).read_bytes())
                self.assertEqual(expected, json.loads((directory / "manifest.json").read_text()))
            for change in ({lane + "manifest.json": json.dumps(dict(expected, source="other")).encode()},
                           {lane + expected["package"]: b"tampered"}):
                with tempfile.TemporaryDirectory() as tmp:
                    with self.assertRaises(ValueError):
                        pins.embed_debian((files | change).__getitem__, "arm64-v8a", Path(tmp))
                    self.assertFalse(list(Path(tmp).rglob("*")))
        finally:
            pins.DEBIAN_PINS = previous


if __name__ == "__main__":
    unittest.main()
