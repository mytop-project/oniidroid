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
        line = "Signer #1 certificate SHA-256 digest: " + SIGNER
        verify_signer(line)
        for bad in ("", line.replace(SIGNER, "b"*64), line+"\nSigner #2 certificate SHA-256 digest: "+SIGNER):
            with self.assertRaises(ValueError):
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
