import unittest
import tempfile
import zipfile
from pathlib import Path
from verify_unstable_artifact import verify_run, verify_signer, verify_metadata, extract_artifact, FILES, SIGNER, PACKAGE, BASE_VERSION

SHA = "a" * 40
RUN = "123"
VERSION = 4864
NAME = f"{BASE_VERSION}-dev.{VERSION}"

class ArtifactTests(unittest.TestCase):
    def run_record(self, **kw):
        r = {"id": int(RUN), "head_sha": SHA, "head_branch": "unstable", "event": "workflow_dispatch",
             "status": "completed", "conclusion": "success", "path": ".github/workflows/android-build.yml"}
        r.update(kw)
        return r
    def jobs(self):
        return [{"name": n, "conclusion": "success"} for n in ("resolve", "build", "checks / checks")] + [
            {"name": n, "conclusion": "skipped"} for n in ("publish", "publish-bridge", "publish-unstable")]
    def test_exact_run_and_checks_required(self):
        verify_run(self.run_record(), self.jobs(), SHA, RUN)
        for kw in ({"head_branch": "develop"}, {"head_sha": "b"*40}, {"conclusion": "failure"},
                   {"event": "push"}, {"path": ".github/workflows/other.yml"}):
            with self.assertRaises(ValueError):
                verify_run(self.run_record(**kw), self.jobs(), SHA, RUN)
        changed = self.jobs(); changed[2]["conclusion"] = "skipped"
        with self.assertRaises(ValueError):
            verify_run(self.run_record(), changed, SHA, RUN)
        changed = self.jobs(); changed[3]["conclusion"] = "success"
        with self.assertRaises(ValueError):
            verify_run(self.run_record(), changed, SHA, RUN)
    def test_archive_requires_exact_expected_members(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            archive = root / "build.zip"
            with zipfile.ZipFile(archive, "w") as z:
                for member in FILES:
                    z.writestr(member, b"fixture")
            extract_artifact(archive, root / "good")
            self.assertEqual({str(p.relative_to(root / "good")) for p in (root / "good").rglob("*") if p.is_file()}, FILES)
            with zipfile.ZipFile(archive, "a") as z:
                z.writestr("../bad", b"fixture")
            with self.assertRaises(ValueError):
                extract_artifact(archive, root / "bad")

    def test_original_signer_exactly_one(self):
        # Exact output prefixes observed on official SDK 35 and 37.
        header = "Verifies\nVerified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: 1\n"
        legacy = "Signer #1 certificate SHA-256 digest: " + SIGNER
        scheme = "V2 Signer: certificate SHA-256 digest: " + SIGNER
        for line in (legacy, scheme, scheme.replace(SIGNER, SIGNER.upper())):
            verify_signer(header + line)
        for bad in ("", legacy, header + legacy.replace(SIGNER, "b"*64),
                    header + scheme.replace(SIGNER, "bad"), header + scheme + "\n" + legacy,
                    header + legacy + "\nSigner #2 certificate SHA-256 digest: " + SIGNER,
                    header + scheme + "\nV3 Signer: certificate SHA-256 digest: " + SIGNER,
                    header.replace("signers: 1", "signers: 2") + scheme,
                    header.replace("Scheme v2): true", "Scheme v2): false") + scheme,
                    header + "Verified using v3 scheme (APK Signature Scheme v3): true\n" + scheme,
                    header + scheme.replace("V2 Signer:", "Unknown Signer:"),
                    header + scheme + "\nV2 Signer: certificate SHA-256 digest: malformed"):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                verify_signer(bad)
    def test_metadata_commit_and_origin(self):
        info = {"formatVersion":1, "applicationId":PACKAGE, "commit":SHA, "versionCode":VERSION,
                "versionName":NAME, "apkName":"oniidroid.apk", "debugApkName":"oniidroid-debug.apk"}
        change = {"builds":[{"versionCode":VERSION,"versionName":NAME,"commit":SHA}]}
        provenance = {"sourceCommit":SHA,"workflowRef":"refs/heads/unstable","workflowCommit":SHA,
                      "runId":RUN,"historical":False,"releaseSigning":True}
        self.assertEqual(verify_metadata(info,change,provenance,SHA,RUN),VERSION)
        for bad in ({"workflowRef":"refs/heads/develop"},{"historical":True},{"releaseSigning":False},{"runId":"124"}):
            with self.assertRaises(ValueError):
                verify_metadata(info,change,{**provenance,**bad},SHA,RUN)
        with self.assertRaises(ValueError):
            verify_metadata({**info,"applicationId":"dev.droidtop.app"},change,provenance,SHA,RUN)

if __name__ == "__main__":
    unittest.main()
