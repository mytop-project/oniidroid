"""Exercise the XML comment check against small source trees."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("check_xml_comments.py")


class XmlCommentCheck(unittest.TestCase):
    def check_tree(self, files):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name, contents in files.items():
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(contents, encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(SCRIPT)], cwd=root, capture_output=True, text=True
            )

    def test_ignores_vendor_build_git_and_text_outside_comments(self):
        bad = "<!-- a -- bad comment -->"
        result = self.check_tree({
            "vendor/dependency.xml": bad,
            "app/build/output.xml": bad,
            ".git/ignored.xml": bad,
            "app/ignored.txt": bad,
            "app/strings.xml": "<root>text -- with — dashes<!-- a safe comment --></root>",
        })
        self.assertEqual(result.returncode, 0)
        self.assertEqual(result.stdout, "XML comments clean.\n")
        self.assertEqual(result.stderr, "")

    def test_reports_comment_start_line_and_one_diagnostic_per_comment(self):
        result = self.check_tree({
            "src/manifest.xml": (
                "<root>\n<!-- begins here\n  — and -- are both present -->\n"
                "<!-- en – dash -->\n<!-- em — dash --></root>\n"
            ),
        })
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stderr, "")
        self.assertEqual(result.stdout.splitlines(), [
            "XML comments that will break ManifestMerger2/strict parsers:",
            "src/manifest.xml:2: '--' inside an XML comment",
            "src/manifest.xml:4: '–' inside an XML comment",
            "src/manifest.xml:5: '—' inside an XML comment",
            "",
            "3 bad comment(s). Replace '--' with a single dash or rephrase.",
        ])
