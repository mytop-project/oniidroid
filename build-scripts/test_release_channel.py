"""Offline checks for fast-forward-only updater tags; no real API calls."""
import json
import subprocess
import unittest
from unittest.mock import patch

import release_channel as release


OLD = "1" * 40
NEW = "2" * 40


def reply(obj=None, error=""):
    return subprocess.CompletedProcess([], bool(error), json.dumps(obj), error)


class ChannelTagTests(unittest.TestCase):
    def test_missing_channel_is_created_without_force(self):
        with patch.object(release, "gh", side_effect=[reply(error="HTTP 404"), reply({})]) as gh:
            release.point_tag("oniidroid-stable", NEW)
        self.assertEqual(2, gh.call_count)
        args = gh.call_args.args
        self.assertIn("POST", args)
        self.assertIn("ref=refs/tags/oniidroid-stable", args)
        self.assertNotIn("force=true", args)

    def test_ancestor_is_advanced_with_nonforced_update(self):
        with patch.object(release, "gh", side_effect=[
            reply({"object": {"type": "commit", "sha": OLD}}),
            reply({"status": "ahead", "behind_by": 0, "base_commit": {"sha": OLD}, "merge_base_commit": {"sha": OLD}}),
            reply({}),
        ]) as gh:
            release.point_tag("oniidroid-testing", NEW)
        self.assertIn(f"/compare/{OLD}...{NEW}", gh.call_args_list[1].args[1])
        self.assertIn("PATCH", gh.call_args.args)
        self.assertIn("force=false", gh.call_args.args)
        self.assertNotIn("force=true", gh.call_args.args)

    def test_same_sha_does_not_write(self):
        with patch.object(release, "gh", return_value=reply({"object": {"type": "commit", "sha": NEW}})) as gh:
            release.point_tag("stable", NEW)
        self.assertEqual(1, gh.call_count)

    def test_behind_divergent_or_unverified_base_never_written(self):
        for status, base in [("behind", OLD), ("diverged", OLD), ("ahead", NEW)]:
            with self.subTest(status=status, base=base), patch.object(release, "gh", side_effect=[
                reply({"object": {"type": "commit", "sha": OLD}}),
                reply({"status": status, "behind_by": 0, "base_commit": {"sha": OLD}, "merge_base_commit": {"sha": base}}),
            ]) as gh, self.assertRaises(SystemExit):
                release.point_tag("testing", NEW)
            self.assertEqual(2, gh.call_count)

    def test_read_failure_is_not_missing_tag(self):
        with patch.object(release, "gh", return_value=reply(error="HTTP 403")) as gh, self.assertRaises(SystemExit):
            release.point_tag("stable", NEW)
        self.assertEqual(1, gh.call_count)

    def test_versioned_tag_and_annotated_tag_are_never_replaced(self):
        with patch.object(release, "gh") as gh, self.assertRaises(SystemExit):
            release.point_tag("oniidroid-v0.2.0-dev.42", NEW)
        gh.assert_not_called()
        with patch.object(release, "gh", return_value=reply({"object": {"type": "tag", "sha": OLD}})) as gh, self.assertRaises(SystemExit):
            release.point_tag("stable", NEW)
        self.assertEqual(1, gh.call_count)


if __name__ == "__main__":
    unittest.main()
