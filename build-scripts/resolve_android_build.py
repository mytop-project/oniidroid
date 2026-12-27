"""Resolve an Android qualification source without exposing release signing to other revisions."""
import json
import os
import re
import subprocess
import sys
from urllib.parse import quote

SHA = re.compile(r"[0-9a-f]{40}")
RELEASE = {"refs/heads/unstable", "refs/heads/testing", "refs/heads/stable"}
BRANCHES = RELEASE | {"refs/heads/develop"}


def sha(value):
    if not isinstance(value, str) or not SHA.fullmatch(value):
        raise ValueError("Expected an immutable commit SHA")
    return value


def resolve(source_ref, event_ref, event_sha, event, api, *, legacy=False, publish=False, bridge=False, publish_run=""):
    event_sha = sha(event_sha)
    if event_ref not in BRANCHES:
        raise ValueError("Run this workflow from develop or a designated release branch")
    if event not in ("push", "workflow_dispatch"):
        raise ValueError("Unsupported build event")
    if publish_run:
        if (event_ref != "refs/heads/unstable" or event != "workflow_dispatch" or source_ref
                or legacy or bridge or not publish or not re.fullmatch(r"[1-9][0-9]{0,19}", publish_run)):
            raise ValueError("Promotion needs the actual unstable branch, explicit publication and a prior run ID")
        return {"source_sha": event_sha, "historical": False, "signing": False,
                "embed_carabiner": False, "publish_run": publish_run}
    if source_ref:
        if event != "workflow_dispatch" or legacy or publish or bridge:
            raise ValueError("Explicit revision builds are qualification-only")
        if SHA.fullmatch(source_ref):
            # Immutable SHA selection is confined to the history of the selected trusted branch.
            comparison = api("compare/" + source_ref + "..." + event_sha)
            if (comparison.get("status") not in ("ahead", "identical")
                    or comparison.get("behind_by") != 0
                    or comparison.get("base_commit", {}).get("sha") != source_ref
                    or comparison.get("merge_base_commit", {}).get("sha") != source_ref):
                raise ValueError("SHA is not a proved ancestor of the selected branch")
            source = source_ref
        elif source_ref.startswith(("refs/heads/", "refs/tags/")):
            if source_ref == "refs/heads/main" or source_ref.startswith("refs/heads/review/"):
                raise ValueError("Select a product branch or release tag, not main or a review branch")
            if subprocess.run(["git", "check-ref-format", source_ref], capture_output=True).returncode:
                raise ValueError("Invalid source ref")
            ref = api("git/ref/" + quote(source_ref.removeprefix("refs/"), safe="/"))
            if ref.get("ref") != source_ref:
                raise ValueError("Unexpected source ref")
            obj = ref.get("object", {})
            for _ in range(8):
                obj_sha = sha(obj.get("sha"))
                if obj.get("type") == "commit":
                    source = obj_sha
                    break
                if obj.get("type") != "tag" or not source_ref.startswith("refs/tags/"):
                    raise ValueError("Ref must resolve to a commit")
                tag = api("git/tags/" + obj_sha)
                if tag.get("sha") != obj_sha:
                    raise ValueError("Unexpected annotated tag")
                obj = tag.get("object", {})
            else:
                raise ValueError("Too many nested annotated tags")
        else:
            raise ValueError("Use refs/heads/NAME, refs/tags/NAME or a full commit SHA")
        return {"source_sha": source, "historical": True, "signing": False, "embed_carabiner": False, "publish_run": ""}
    if event_ref == "refs/heads/develop" and (legacy or publish or bridge):
        raise ValueError("Develop builds are qualification-only")
    if event_ref == "refs/heads/unstable" and (publish or bridge):
        raise ValueError("Build unstable first without publication; promote the verified artifact separately")
    return {"source_sha": event_sha, "historical": False, "signing": event_ref in RELEASE,
            "embed_carabiner": event_ref in ("refs/heads/develop", "refs/heads/unstable"), "publish_run": ""}


def main():
    repo = os.environ["GITHUB_REPOSITORY"]
    def api(path):
        return json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/{path}"], text=True))
    try:
        result = resolve(os.environ.get("SOURCE_REF", ""), os.environ["GITHUB_REF"],
                         os.environ["GITHUB_SHA"], os.environ["GITHUB_EVENT_NAME"], api,
                         legacy=os.environ.get("LEGACY_IDENTITY") == "true",
                         publish=os.environ.get("PUBLISH_ONIIDROID") == "true",
                         bridge=os.environ.get("PUBLISH_BRIDGE") == "true",
                         publish_run=os.environ.get("PUBLISH_RUN_ID", ""))
    except (ValueError, KeyError, TypeError, subprocess.CalledProcessError) as exc:
        sys.exit(str(exc))
    with open(os.environ["GITHUB_OUTPUT"], "a") as out:
        for key, value in result.items():
            out.write(f"{key}={str(value).lower()}\n")
    print(f"Resolved source {result['source_sha']}; release signing: {result['signing']}")


if __name__ == "__main__":
    main()
