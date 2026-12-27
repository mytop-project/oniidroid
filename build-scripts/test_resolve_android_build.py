import unittest
from resolve_android_build import resolve

A, B, C = "a" * 40, "b" * 40, "c" * 40

class ResolveTests(unittest.TestCase):
    def api(self, path):
        return {
            "compare/" + B + "..." + A: {"status": "ahead", "behind_by": 0,
                "base_commit": {"sha": B}, "merge_base_commit": {"sha": B}},
            "compare/" + C + "..." + A: {"status": "diverged", "behind_by": 1,
                "base_commit": {"sha": C}, "merge_base_commit": {"sha": B}},
            "git/ref/heads/other": {"ref": "refs/heads/other", "object": {"type": "commit", "sha": B}},
            "git/ref/tags/v1": {"ref": "refs/tags/v1", "object": {"type": "tag", "sha": C}},
            "git/tags/" + C: {"sha": C, "object": {"type": "commit", "sha": B}},
        }[path]

    def call(self, source="", branch="develop", **kw):
        return resolve(source, "refs/heads/" + branch, A, "workflow_dispatch", self.api, **kw)

    def test_develop_default_has_no_release_signing(self):
        self.assertEqual(self.call(), {"source_sha": A, "historical": False, "signing": False, "embed_carabiner": True, "publish_run": ""})

    def test_unstable_build_signs_but_cannot_publish(self):
        self.assertTrue(self.call(branch="unstable")["signing"])
        self.assertTrue(self.call(branch="unstable")["embed_carabiner"])
        with self.assertRaises(ValueError):
            self.call(branch="unstable", publish=True)

    def test_promotion_is_explicit_unstable_previous_run_only(self):
        r = self.call(branch="unstable", publish=True, publish_run="123")
        self.assertEqual(r["publish_run"], "123")
        self.assertFalse(r["signing"])
        for branch, flags in (("develop", {"publish": True}), ("unstable", {}), ("stable", {"publish": True})):
            with self.assertRaises(ValueError):
                self.call(branch=branch, publish_run="123", **flags)
        with self.assertRaises(ValueError):
            self.call(B, "unstable", publish=True, publish_run="123")

    def test_explicit_ref_never_signs_even_from_unstable(self):
        for source in (B, "refs/heads/other", "refs/tags/v1"):
            result = self.call(source, "unstable")
            self.assertEqual(result["source_sha"], B)
            self.assertTrue(result["historical"])
            self.assertFalse(result["signing"])
            self.assertFalse(result["embed_carabiner"])

    def test_unrelated_sha_untrusted_branch_and_publication_refused(self):
        for source in (C, "main", "refs/heads/main", "refs/heads/review/test", "refs/heads/.."):
            with self.assertRaises(ValueError):
                self.call(source)
        for flags in ({"legacy": True}, {"publish": True}, {"bridge": True}):
            with self.assertRaises(ValueError):
                self.call(B, "unstable", **flags)
        with self.assertRaises(ValueError):
            self.call(branch="main")

if __name__ == "__main__":
    unittest.main()
