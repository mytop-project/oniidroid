"""Verify a previous exact unstable build before publishing its original bytes."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import zipfile
from release_channel import BASE_VERSION, version_code

PACKAGE = "com.oniimediaworks.oniidroid"
SIGNER = "38b1ef4bc47fa8cd62ffcbb43fa85d7f450e9c2d4a8b690776d2218b23f0749f"
FILES = {"apk/release/app-release.apk", "apk/debug/app-debug.apk", "release-info.json",
         "changelog.json", "build-provenance.json"}
HEX = re.compile(r"[0-9a-f]{64}")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def sha256(path):
    with open(path, "rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def verify_run(run, jobs, source, run_id):
    require(str(run.get("id")) == run_id and run.get("head_sha") == source
            and run.get("head_branch") == "unstable" and run.get("event") == "workflow_dispatch"
            and run.get("status") == "completed" and run.get("conclusion") == "success"
            and run.get("path", "").split("@")[0] == ".github/workflows/android-build.yml",
            "Not the completed successful unstable workflow for this exact commit")
    for name in ("resolve", "build", "checks / checks"):
        matches = [j for j in jobs if j.get("name") == name]
        require(len(matches) == 1 and matches[0].get("conclusion") == "success",
                "Missing successful required job: " + name)
    for name in ("publish", "publish-bridge", "publish-unstable"):
        require(not any(j.get("name") == name and j.get("conclusion") != "skipped" for j in jobs),
                "The build run was not a nonpublishing qualification")


def extract_artifact(archive, outputs):
    require(not outputs.exists(), "Output directory already exists")
    with zipfile.ZipFile(archive) as z:
        members = [m for m in z.infolist() if not m.is_dir()]
        require(set(m.filename for m in members) == FILES and len(members) == len(FILES),
                "Unexpected or duplicate artifact members")
        require(sum(m.file_size for m in members) <= 2_000_000_000, "Artifact too large")
        for m in members:
            require(not stat.S_ISLNK(m.external_attr >> 16), "Artifact has a symlink")
        outputs.mkdir()
        for m in members:
            dest = outputs / m.filename
            dest.parent.mkdir(parents=True, exist_ok=True)
            with z.open(m) as src, open(dest, "xb") as dst:
                shutil.copyfileobj(src, dst)


def verify_metadata(info, changelog, provenance, source, run_id):
    version = info.get("versionCode")
    require(type(version) is int and version > 0 and info.get("formatVersion") == 1
            and info.get("applicationId") == PACKAGE and info.get("commit") == source
            and info.get("versionName") == f"{BASE_VERSION}-dev.{version}"
            and info.get("apkName") == "oniidroid.apk" and info.get("debugApkName") == "oniidroid-debug.apk",
            "Wrong app, release version or source metadata")
    require(provenance == {"sourceCommit": source, "workflowRef": "refs/heads/unstable",
                           "workflowCommit": source, "runId": run_id, "historical": False,
                           "releaseSigning": True}, "Artifact is not an ordinary unstable signed build")
    entries = changelog.get("builds", [])
    require(bool(entries) and entries[0].get("versionCode") == version
            and entries[0].get("commit") == source and entries[0].get("versionName") == info["versionName"],
            "Changelog does not match the exact build")
    return version


def verify_signer(output):
    # SDK 35 reports "Signer #1", SDK 37 reports the actual scheme's "V2 Signer:".
    # Require cryptographic success, the one admitted scheme and exactly one signer.
    lines = output.splitlines()
    require(lines.count("Verifies") == 1
            and [line for line in lines if line.startswith("Number of signers:")] == ["Number of signers: 1"],
            "APK does not have exactly one verified signer")
    schemes = [line for line in lines if line.startswith("Verified using ") and line.endswith(": true")]
    require(schemes == ["Verified using v2 scheme (APK Signature Scheme v2): true"],
            "Wrong APK signing scheme")
    # Count all certificate-digest records before parsing: an unknown label, malformed
    # digest or additional signer is a failure, not a line silently ignored by regex.
    certs = [line for line in lines if "certificate SHA-256 digest:" in line]
    require(len(certs) == 1, "Missing or ambiguous APK signing identity")
    signer = re.fullmatch(r"(?:Signer #1|V2 Signer:) certificate SHA-256 digest: ([0-9a-fA-F]{64})", certs[0])
    require(signer is not None and signer.group(1).lower() == SIGNER, "Wrong APK signing identity")


def verify_apk(apk, expected_digest, version, version_name, build_tools, pins, manifest):
    require(isinstance(expected_digest, str) and HEX.fullmatch(expected_digest.lower())
            and sha256(apk) == expected_digest.lower(), "APK digest mismatch")
    result = subprocess.check_output([str(build_tools / "apksigner"), "verify", "--verbose", "--print-certs", str(apk)], text=True)
    verify_signer(result)
    badging = subprocess.check_output([str(build_tools / "aapt"), "dump", "badging", str(apk)], text=True)
    require(re.search(r"^package: name='" + re.escape(PACKAGE) + r"' versionCode='" + str(version)
                      + r"' versionName='" + re.escape(version_name) + r"'", badging, re.M),
            "APK manifest does not match the expected app/version")
    with zipfile.ZipFile(apk) as z:
        for series, abi in pins.PINS:
            prefix = f"assets/carabinereview/{series}/{abi}/"
            expected = pins.manifest_for(series, abi)
            require(json.loads(z.read(prefix + "manifest.json")) == expected,
                    "Wrong embedded Carabiner manifest")
            for name, digest in ((expected["package"], expected["packageSha256"]),
                                 (expected["key"], expected["keySha256"])):
                require(hashlib.sha256(z.read(prefix + name)).hexdigest() == digest,
                        "Wrong embedded Carabiner package or key")
        for abi in pins.DEBIAN_PINS:
            prefix = f"assets/carabinereview/debian13/{abi}/"
            expected = pins.debian_manifest_for(abi)
            require(json.loads(z.read(prefix + "manifest.json")) == expected,
                    "Wrong embedded Carabiner Debian manifest")
            require(hashlib.sha256(z.read(prefix + expected["package"])).hexdigest() == expected["packageSha256"],
                    "Wrong embedded Carabiner Debian package")
        require(z.read("assets/changelog.json") == manifest, "Embedded changelog differs from release metadata")


def api(repo, path):
    return json.loads(subprocess.check_output(["gh", "api", f"repos/{repo}/{path}"], text=True))


def main():
    run_id, source, output_arg = sys.argv[1:]
    require(re.fullmatch(r"[1-9][0-9]{0,19}", run_id) and re.fullmatch(r"[0-9a-f]{40}", source),
            "Expected numeric run ID and immutable source")
    repo = os.environ["GITHUB_REPOSITORY"]
    require(os.environ.get("GITHUB_REF") == "refs/heads/unstable" and os.environ.get("GITHUB_SHA") == source,
            "Promotion is only from the actual unstable branch")
    require(api(repo, "git/ref/heads/unstable")["object"]["sha"] == source, "Unstable moved")
    run = api(repo, "actions/runs/" + run_id)
    jobs = api(repo, "actions/runs/" + run_id + "/jobs?per_page=100&filter=latest")
    verify_run(run, jobs.get("jobs", []), source, run_id)
    arts = api(repo, "actions/runs/" + run_id + "/artifacts?per_page=100")
    matching = [a for a in arts.get("artifacts", []) if a.get("name") == "droidtop-apk" and not a.get("expired")]
    require(len(matching) == 1, "Expected exactly one unexpired APK artifact")
    art = matching[0]
    digest = art.get("digest", "")
    require(re.fullmatch(r"sha256:[0-9a-f]{64}", digest), "Missing official artifact SHA256")
    outputs = Path(output_arg)
    archive = outputs.with_suffix(".zip")
    require(not archive.exists(), "Archive already exists")
    # Curl drops Authorization when following the signed storage redirect to a different host.
    subprocess.run(["curl", "-fsSL", "--retry", "3", "--config", "-", "--output", str(archive),
                    f"https://api.github.com/repos/{repo}/actions/artifacts/{int(art['id'])}/zip"],
                   input=('header = "Authorization: Bearer ' + os.environ["GH_TOKEN"] + '"\n').encode(), check=True)
    require(sha256(archive) == digest.removeprefix("sha256:"), "Artifact archive digest mismatch")
    extract_artifact(archive, outputs)
    info = json.loads((outputs / "release-info.json").read_text())
    manifest = (outputs / "changelog.json").read_bytes()
    provenance = json.loads((outputs / "build-provenance.json").read_text())
    version = verify_metadata(info, json.loads(manifest), provenance, source, run_id)
    require(version == version_code(source), "Version code does not match the exact source history")
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools"
    candidates = sorted((p for p in tools.iterdir() if (p / "apksigner").is_file() and (p / "aapt").is_file()),
                        key=lambda p: tuple(int(n) for n in re.findall(r"[0-9]+", p.name)))
    require(bool(candidates), "No Android APK verification tools")
    spec = importlib.util.spec_from_file_location("carabiner_pins", Path(__file__).with_name("fetch-carabiner-review.py"))
    pins = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(pins)
    verify_apk(outputs / "apk/release/app-release.apk", info["apkSha256"], version, info["versionName"], candidates[-1], pins, manifest)
    verify_apk(outputs / "apk/debug/app-debug.apk", info["debugApkSha256"], version, info["versionName"], candidates[-1], pins, manifest)
    tags = subprocess.check_output(["git", "ls-remote", "--tags", "origin", "refs/tags/oniidroid-v*-dev.*"], text=True)
    existing = [int(m.group(1)) for m in re.finditer(r"refs/tags/oniidroid-v[0-9]+\.[0-9]+\.[0-9]+-dev\.([0-9]+)(?:\^\{\})?$", tags, re.M)]
    require(not existing or version > max(existing), "Dev update is not newer than the existing feed")
    tag = "oniidroid-v" + info["versionName"]
    status = subprocess.run(["gh", "api", f"repos/{repo}/git/ref/tags/{tag}"], capture_output=True, text=True)
    require(status.returncode != 0 and "HTTP 404" in status.stderr, "Release tag exists or registry could not be checked")
    require(api(repo, "git/ref/heads/unstable")["object"]["sha"] == source, "Unstable moved during verification")
    print(f"Verified unstable run {run_id}, artifact {art['id']} {digest}, version {version}, signer {SIGNER}")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as e:
        sys.exit(str(e))
