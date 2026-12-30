#!/usr/bin/env python3
"""Require the published platform data channel to cover this APK's exact bundled snapshot."""
import json
import re
import subprocess

REPO = "mytop-project/oniidroid-platforms"


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", path], text=True))


def revision(value):
    if not isinstance(value, str) or not re.fullmatch("[0-9a-f]{40}", value):
        raise ValueError("Invalid platform revision")
    return value


def check_release(pin, stable, comparison, index_record):
    revision(pin)
    revision(stable)
    if comparison.get("status") not in ("ahead", "identical") or comparison.get("merge_base_commit", {}).get("sha") != pin:
        raise ValueError("Published platform data does not include the bundled snapshot")
    if index_record.get("type") != "file" or index_record.get("path") != "index.json" or index_record.get("size", 0) <= 0:
        raise ValueError("Published platform data has no index")
    return stable


def main():
    pin = revision(git("rev-parse", "HEAD:vendor/droidtop-platforms"))
    stable = revision(api(f"repos/{REPO}/git/ref/heads/stable")["object"]["sha"])
    comparison = api(f"repos/{REPO}/compare/{pin}...{stable}")
    index_record = api(f"repos/{REPO}/contents/index.json?ref={stable}")
    check_release(pin, stable, comparison, index_record)
    # The index and ancestry were read from the immutable stable revision, not a second mutable ref.
    latest = revision(api(f"repos/{REPO}/git/ref/heads/stable")["object"]["sha"])
    if stable != latest:
        raise ValueError("Platform data changed during release check; retry")
    print(f"Published platform data {stable} covers bundled snapshot {pin}")


if __name__ == "__main__":
    main()
