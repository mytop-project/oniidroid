"""Static admission checks for the auxiliary release-producing jobs, never runs a publisher."""
from pathlib import Path
import re
import unittest

WORKFLOWS = Path(__file__).resolve().parents[1] / ".github" / "workflows"
ANDROID_SETUP = WORKFLOWS.parent / "actions" / "android-setup" / "action.yml"
RELEASE_BRANCHES = {"unstable", "testing", "stable"}
# The toolchain sources are already built on designated release branches.
# The Windows-runtime downloads are first introduced as unstable prereleases.
PUBLISHERS = {
    "lsfg-vk-layer": ("build", RELEASE_BRANCHES),
    "mozc-engine": ("build", RELEASE_BRANCHES),
    "rime-engine": ("build", RELEASE_BRANCHES),
    "steamworks-shim": ("release", {"unstable"}),
    "x86_64-guest-libs": ("release", {"unstable"}),
    "x86_64-lavapipe": ("release", {"unstable"}),
    "gpl-source-0f08762e": ("attach", {"stable"}),
}


def read_publisher(workflow, job):
    source = (WORKFLOWS / (workflow + ".yml")).read_text()
    # Read the actual job's top-level condition (as opposed to one of its steps).
    body = re.search(r"(?ms)^  " + re.escape(job) + r":\n(.*?)(?=^  [\w-]+:\s*\n|\Z)", source)
    if body is None:
        raise AssertionError(f"Missing job {workflow}/{job}")
    condition = re.search(r"(?m)^    if: (.+)$", body.group(1))
    if condition is None:
        raise AssertionError(f"No exact publish condition for {workflow}/{job}")
    return source, condition.group(1)


class AuxiliaryReleaseTests(unittest.TestCase):
    def test_publisher_exact_github_branch_admission(self):
        for workflow, (job, allowed) in PUBLISHERS.items():
            with self.subTest(workflow=workflow):
                source, condition = read_publisher(workflow, job)
                prefix = "github.server_url == 'https://github.com' && "
                self.assertTrue(condition.startswith(prefix), condition)
                branch_condition = condition[len(prefix):]
                # The supported grammar here is a single equality or a
                # parenthesized OR of exact equalities; never a negated guard,
                # wildcard, tag, startsWith, or implicit dispatch exception.
                if branch_condition.startswith("("):
                    self.assertTrue(branch_condition.endswith(")"))
                    branch_condition = branch_condition[1:-1]
                refs = []
                for equality in branch_condition.split(" || "):
                    match = re.fullmatch(r"github\.ref == 'refs/heads/([\w-]+)'", equality)
                    self.assertIsNotNone(match, equality)
                    refs.append(match.group(1))
                self.assertEqual(set(refs), allowed)
                self.assertEqual(len(refs), len(allowed))
                checks = {"develop", "main", "review/candidate", "feature",
                          "unstable", "testing", "stable", "stable-copy"}
                for server in ("https://github.com", "https://forgejo.invalid"):
                    for ref in [f"refs/heads/{branch}" for branch in checks] + ["refs/tags/stable", "refs/pull/8/merge"]:
                        admitted = server == "https://github.com" and ref in {f"refs/heads/{branch}" for branch in refs}
                        expected = server == "https://github.com" and ref in {f"refs/heads/{branch}" for branch in allowed}
                        self.assertEqual(admitted, expected, (server, ref))
                # No publisher starts from an unrestricted push branch list.
                push = re.search(r"(?m)^  push:\n    branches: \[([^\]]+)\]", source)
                self.assertIsNotNone(push)
                self.assertEqual({v.strip() for v in push.group(1).split(",")}, allowed)


class GradleCacheWriteContractTests(unittest.TestCase):
    @staticmethod
    def write_expr(path):
        text = path.read_text()
        match = re.search(r"gradle-cache-write: >-\n\s+\$\{\{(.*?)\}\}", text, re.S)
        if match is None:
            raise AssertionError(f"No Gradle cache policy in {path.name}")
        return " ".join(match.group(1).split()), text

    def test_composite_defaults_read_only(self):
        text = ANDROID_SETUP.read_text()
        self.assertRegex(text, r'(?s)inputs:\n  gradle-cache-write:.*?default: "false"')
        self.assertIn("cache-read-only: ${{ inputs.gradle-cache-write != 'true' }}", text)
        self.assertNotRegex(text, r"(?m)^\s*(cache-encryption-key|cache-write-only):")
        # Other callers do not opt into writes implicitly.
        calls = [p.name for p in WORKFLOWS.glob("*.yml")
                 if "gradle-cache-write:" in p.read_text()]
        self.assertEqual(set(calls), {"android-build.yml", "android-checks.yml"})

    def test_checks_writes_only_trusted_exact_branch_source(self):
        expr, _ = self.write_expr(WORKFLOWS / "android-checks.yml")
        expected = (
            "github.server_url == 'https://github.com' && "
            "github.repository == 'mytop-project/oniidroid' && "
            "(github.event_name == 'push' || github.event_name == 'workflow_dispatch') && "
            "(github.ref == 'refs/heads/develop' || github.ref == 'refs/heads/unstable' || "
            "github.ref == 'refs/heads/testing' || github.ref == 'refs/heads/stable') && "
            "(inputs.source_sha || github.sha) == github.sha"
        )
        self.assertEqual(expr, expected)

    def test_build_writes_only_unsigned_ordinary_develop_dispatch(self):
        expr, text = self.write_expr(WORKFLOWS / "android-build.yml")
        expected = (
            "github.server_url == 'https://github.com' && "
            "github.repository == 'mytop-project/oniidroid' && "
            "github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/develop' && "
            "needs.resolve.outputs.signing == 'false' && "
            "needs.resolve.outputs.historical == 'false' && "
            "needs.resolve.outputs.source_sha == github.sha"
        )
        self.assertEqual(expr, expected)
        self.assertEqual(text.count("gradle-cache-write:"), 1)


if __name__ == "__main__":
    unittest.main()
