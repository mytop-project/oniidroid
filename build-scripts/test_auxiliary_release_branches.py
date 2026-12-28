"""Static admission checks for the auxiliary release-producing jobs, never runs a publisher."""
from pathlib import Path
import re
import unittest

WORKFLOWS = Path(__file__).resolve().parents[1] / ".github" / "workflows"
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


if __name__ == "__main__":
    unittest.main()
