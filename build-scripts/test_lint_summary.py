"""Exercise the lint log formatter with the paths emitted by Android lint."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from xml.etree import ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]


class LintSummary(unittest.TestCase):
    def test_absolute_checkout_paths_group_by_module_and_severity(self):
        report = ET.Element("issues")
        for severity, path in (
            ("Warning", ROOT / "shell-default/res/layout/widget.xml"),
            ("Warning", "../../app/src/main/res/layout/home.xml"),
            ("Error", ROOT / "shell-default/wm_shared/src/Framework.kt"),
            ("Error", "/external/dependency/src/Other.kt"),
        ):
            issue = ET.SubElement(report, "issue", id="InlinedApi", severity=severity)
            ET.SubElement(issue, "location", file=str(path), line="42")

        with tempfile.TemporaryDirectory() as directory:
            fixture = Path(directory) / "lint.xml"
            ET.ElementTree(report).write(fixture)
            output = subprocess.check_output(
                [sys.executable, "-I", ROOT / "scripts/lint-summary.py", fixture],
                text=True,
            )

        self.assertIn("2  InlinedApi (Warning)  shell-default 1, app 1", output)
        self.assertIn("2  InlinedApi (Error)  vendored 1, ? 1", output)
        self.assertIn("widget.xml:42", output)
        self.assertNotIn("Framework.kt:42", output)

    def test_unavailable_reports_do_not_mask_gradle_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            missing = Path(directory) / "missing.xml"
            partial = Path(directory) / "partial.xml"
            partial.write_text("<issues><issue", encoding="utf-8")

            for fixture in (missing, partial):
                with self.subTest(report=fixture.name):
                    result = subprocess.run(
                        [sys.executable, "-I", ROOT / "scripts/lint-summary.py", fixture],
                        capture_output=True,
                        text=True,
                    )
                    self.assertEqual(result.returncode, 0)
                    self.assertEqual(result.stderr, "")
                    self.assertEqual(len(result.stdout.splitlines()), 1)
                    self.assertTrue(result.stdout.startswith(
                        f"lint-summary: no readable report at {fixture}: "
                    ))
