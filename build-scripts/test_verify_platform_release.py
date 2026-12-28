import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("verify_platform_release", Path(__file__).with_name("verify-platform-release.py"))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class PlatformReleaseTest(unittest.TestCase):
    pin = "a" * 40
    stable = "b" * 40
    index = {"type": "file", "path": "index.json", "size": 100}

    def test_release_covers_bundle(self):
        self.assertEqual(module.check_release(self.pin, self.stable, {"status": "ahead", "merge_base_commit": {"sha": self.pin}}, self.index), self.stable)

    def test_release_equals_bundle(self):
        self.assertEqual(module.check_release(self.pin, self.pin, {"status": "identical", "merge_base_commit": {"sha": self.pin}}, self.index), self.pin)

    def test_older_divergent_or_unrelated_data_refused(self):
        for status, merge_base in [("behind", self.stable), ("diverged", self.pin), ("ahead", self.stable)]:
            with self.subTest(status=status), self.assertRaises(ValueError):
                module.check_release(self.pin, self.stable, {"status": status, "merge_base_commit": {"sha": merge_base}}, self.index)

    def test_missing_or_empty_index_refused(self):
        for index in [{}, dict(self.index, size=0), dict(self.index, path="other")]:
            with self.subTest(index=index), self.assertRaises(ValueError):
                module.check_release(self.pin, self.stable, {"status": "ahead", "merge_base_commit": {"sha": self.pin}}, index)

    def test_malformed_revision_refused(self):
        with self.assertRaises(ValueError):
            module.check_release("stable", self.stable, {"status": "identical", "merge_base_commit": {"sha": self.pin}}, self.index)


if __name__ == "__main__":
    unittest.main()
