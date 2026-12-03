"""Exercise the APK ABI report without building an APK."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


SCRIPT = Path(__file__).with_name("abi_sets.py")


class AbiReport(unittest.TestCase):
    def run_report(self, *args):
        return subprocess.run(
            [sys.executable, str(SCRIPT), *args], capture_output=True, text=True
        )

    def report_archive(self, names, *args):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "fixture with spaces.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                for name in names:
                    archive.writestr(name, b"")
            return self.run_report(apk, *args)

    def test_x86_superset_passes_strict_mode(self):
        result = self.report_archive(
            ["lib/arm64-v8a/libsame.so", "lib/x86_64/libsame.so",
             "lib/x86_64/libextra.so", "assets/lib/armeabi-v7a/libignored.so",
             "lib/arm64-v8a/notes.txt"],
            "--require-complete",
        )
        self.assertEqual(result.returncode, 0)
        self.assertEqual(result.stderr, "")
        self.assertEqual(result.stdout.splitlines(), [
            "arm64-v8a: 1 libraries, x86_64: 2",
            "x86_64 holds every arm64-v8a library.",
        ])

    def test_missing_libraries_are_sorted_and_only_strict_mode_fails(self):
        names = ["lib/arm64-v8a/libz.so", "lib/arm64-v8a/liba.so"]
        for flags, status, level in (((), 0, "warning"), (("--require-complete",), 1, "error")):
            with self.subTest(flags=flags):
                result = self.report_archive(names, *flags)
                self.assertEqual(result.returncode, status)
                self.assertEqual(result.stderr, "")
                self.assertEqual(result.stdout.splitlines(), [
                    "arm64-v8a: 2 libraries, x86_64: 0",
                    "2 arm64-v8a libraries have no x86_64 build:",
                    "  liba.so",
                    "  libz.so",
                    f"::{level}::2 arm64-v8a libraries have no x86_64 build: liba.so libz.so",
                ])

    def test_unsupported_abi_fails_even_without_strict_mode(self):
        result = self.report_archive(["lib/x86/", "lib/armeabi-v7a/libold.so"])
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stderr, "")
        self.assertEqual(result.stdout, (
            "::error::the APK carries libraries for ABIs droidtop does not ship: "
            "armeabi-v7a x86\n"
        ))

    def test_missing_apk_is_skipped_but_missing_argument_is_an_error(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "missing.apk"
            missing = self.run_report(apk)
            self.assertEqual(missing.returncode, 0)
            self.assertEqual(missing.stdout, f"abi_sets: no APK at {apk} -- nothing to check.\n")
        usage = self.run_report()
        self.assertEqual(usage.returncode, 2)
        self.assertIn("Usage: abi_sets.py", usage.stderr)
