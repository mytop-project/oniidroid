#!/usr/bin/env python3
"""Which android-build runs the Emulator tests workflow tests (mytop-project/tracker#735).

The release channels are branches (docs/SPEC.md 10b): unstable, testing and stable each build on push, and develop is
excluded from push builds. A nightly run, or a by-hand run without a run id, tests every channel's latest successful build,
or the one channel picked (the owner, 2026-11-29: "We also need those tests to check all three channels"). A push tests
the android-build of the same commit and channel. A given run id is tested as given.

Usage: emulator-build.py --repo OWNER/NAME --event EVENT --ref-name BRANCH --sha SHA [--run-id ID] [--channel NAME|all]
Prints `targets=<JSON list of {"channel", "id"}>` (for $GITHUB_OUTPUT), or exits 1 with the reason. A channel with no
successful build is listed with an empty id, so its test fails visibly rather than being left out. GH_TOKEN is the
token to the API with.
"""

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request

WORKFLOW = "android-build.yml"
CHANNELS = ["unstable", "testing", "stable"]
WAIT_SECONDS = 70 * 60
POLL_SECONDS = 30


def pick(runs, sha):
    """(state, run) for the run of [sha] among [runs]: 'none', 'running', 'failed' or 'success'. A success wins over an earlier failure of the same commit."""
    mine = [r for r in runs if r.get("head_sha") == sha]
    if not mine:
        return "none", None
    for run in mine:
        if run.get("status") == "completed" and run.get("conclusion") == "success":
            return "success", run
    running = [r for r in mine if r.get("status") != "completed"]
    if running:
        return "running", running[0]
    return "failed", mine[0]


def channels_for(event, ref_name, channel):
    """The channels a run tests, or None when it tests one commit's build instead. Pure."""
    if event == "schedule":
        return list(CHANNELS)
    if event == "workflow_dispatch":
        if channel in CHANNELS:
            return [channel]
        if channel in ("", "all"):
            return list(CHANNELS)
    return None


def latest_targets(latest):
    """[{"channel", "id"}] from {channel: run or None}, in CHANNELS order; a channel with no build has an empty id. Pure."""
    return [{"channel": c, "id": str(latest[c]["id"]) if latest.get(c) else ""} for c in CHANNELS if c in latest]


def api(repo, path, token):
    request = urllib.request.Request(
        "https://api.github.com/repos/" + repo + path,
        headers={"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json", "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=60) as response:
        body = response.read()
        return json.loads(body) if body else {}


def runs_of(repo, token, query):
    return api(repo, "/actions/workflows/" + WORKFLOW + "/runs?per_page=30&" + query, token)["workflow_runs"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True)
    parser.add_argument("--event", required=True)
    parser.add_argument("--ref-name", required=True)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--run-id", default="")
    parser.add_argument("--channel", default="all")
    args = parser.parse_args()
    token = os.environ["GH_TOKEN"]

    if args.run_id:
        print("targets=" + json.dumps([{"channel": args.ref_name, "id": args.run_id}]))
        return 0

    # Nightly, or by hand without a run id: each channel's latest successful build.
    channels = channels_for(args.event, args.ref_name, args.channel)
    if channels is not None:
        latest = {}
        for channel in channels:
            runs = runs_of(args.repo, token, "branch=" + channel + "&status=success")
            latest[channel] = runs[0] if runs else None
            if not runs:
                print("No successful android-build run on " + channel + ": its test fails.", file=sys.stderr)
        print("targets=" + json.dumps(latest_targets(latest)))
        return 0

    # A push tests the build of this very commit.
    deadline = time.time() + WAIT_SECONDS
    while True:
        query = "branch=" + args.ref_name + "&head_sha=" + args.sha
        state, run = pick(runs_of(args.repo, token, query), args.sha)
        if state == "success":
            print("targets=" + json.dumps([{"channel": args.ref_name, "id": str(run["id"])}]))
            return 0
        if state == "failed":
            print("android-build run " + str(run["id"]) + " of " + args.sha + " did not succeed (" + str(run.get("conclusion")) + "): there is no build of this commit to test.", file=sys.stderr)
            return 1
        if time.time() > deadline:
            print("Gave up waiting for the android-build run of " + args.sha + ".", file=sys.stderr)
            return 1
        time.sleep(POLL_SECONDS)


if __name__ == "__main__":
    sys.exit(main())
