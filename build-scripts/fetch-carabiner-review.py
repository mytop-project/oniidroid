"""Embed exact signed Alpine and qualified raw Debian Carabiner package snapshots."""
import hashlib
import json
from pathlib import Path
import subprocess

REPOSITORY = "https://mytop-project.github.io/carabiner/apk"
DEBIAN_REPOSITORY = "https://mytop-project.github.io/carabiner/deb"
DEBIAN_SOURCE = "bf28febbe31e8401efa28d0c480748528daa7cd7"
DEBIAN_VERSION = "0.1.0+git20261230003426.bf28febbe31e-1"
DEBIAN_PINS = {
    "arm64-v8a": ("arm64", "f95024e4d548feb62042be168920d25334a8efea8c9470e82a86cbb59a19aa99"),
    "x86_64": ("amd64", "cfe4b356e598d95795b2c2dba1956910d658a54c82d5c155d59fe0447411fc47"),
}
SOURCE = "189bbca55925d2129a2a6caeeaf8ce2ce058a7de"
SOURCES = {"3.23": SOURCE, "3.24": SOURCE}
PACKAGES = {
    "3.23": "mytop-compositor-headless-0.1.0_git20261226-r4.apk",
    "3.24": "mytop-compositor-headless-0.1.0_git20261226-r3.apk",
}
KEY = "onii-rainbow.rsa.pub"
KEY_SHA = "aa611c0260789271b3101fb1901e8a53bdb974a86bbb29b1761bdfb59dcb4348"
PINS = {
    ("3.23", "arm64-v8a"): ("aarch64", "c32a438fa082cd01f2f0f8b6f029c770551e729b4de7cb9654e4abfda0d5a551"),
    ("3.23", "x86_64"): ("x86_64", "4ee59bf88713b6576b26c718f66aa90f47a1b25b050c958afdc83f073403a8c2"),
    ("3.24", "arm64-v8a"): ("aarch64", "30e894873750752b531ada23c47314cfd6cf11547fa848c5ac1200cbb5ab646a"),
    ("3.24", "x86_64"): ("x86_64", "c76f0b025362b8c12a81d68d51e080358adfd9bb390e6eff356def569aba91d3"),
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def manifest_for(series, abi):
    arch, package_sha = PINS[series, abi]
    return {"source": SOURCES[series], "series": series, "arch": arch,
            "package": PACKAGES[series], "packageSha256": package_sha,
            "key": KEY, "keySha256": KEY_SHA}


def embed(read, series, abi, destination):
    expected = manifest_for(series, abi)
    snapshot = f"unstable/snapshots/{expected['source']}/"
    lane = snapshot + f"v{series}/{expected['arch']}/"
    published = json.loads(read(lane + "carabiner-provenance.json"))
    if published != expected:
        raise ValueError("Wrong Carabiner repository provenance")
    package = read(lane + expected["package"])
    key = read(snapshot + KEY)
    if sha(package) != expected["packageSha256"] or sha(key) != expected["keySha256"]:
        raise ValueError("Wrong Carabiner package or signing key")
    out = destination / series / abi
    out.mkdir(parents=True, exist_ok=True)
    (out / expected["package"]).write_bytes(package)
    (out / KEY).write_bytes(key)
    (out / "manifest.json").write_text(json.dumps(expected, sort_keys=True) + "\n")


def debian_manifest_for(abi):
    arch, digest = DEBIAN_PINS[abi]
    package = f"mytop-compositor-headless_{DEBIAN_VERSION}_{arch}.deb"
    return {"source": DEBIAN_SOURCE, "arch": arch, "version": DEBIAN_VERSION,
            "package": package, "packageSha256": digest}


def embed_debian(read, abi, destination):
    expected = debian_manifest_for(abi)
    lane = f"unstable/snapshots/{expected['source']}/{expected['arch']}/"
    published = json.loads(read(lane + "manifest.json"))
    if published != expected:
        raise ValueError("Wrong Carabiner Debian package provenance")
    package = read(lane + expected["package"])
    if sha(package) != expected["packageSha256"]:
        raise ValueError("Wrong Carabiner Debian package bytes")
    out = destination / "debian13" / abi
    out.mkdir(parents=True, exist_ok=True)
    (out / expected["package"]).write_bytes(package)
    (out / "manifest.json").write_text(json.dumps(expected, sort_keys=True) + "\n")


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("destination", type=Path)
    parser.add_argument("--repository", type=Path, help="Local copy of the exact published Alpine repository (for qualification)")
    parser.add_argument("--debian-repository", type=Path, help="Local copy of exact published raw Debian packages (for qualification)")
    args = parser.parse_args()

    def read(path):
        if args.repository:
            return (args.repository / path).read_bytes()
        return subprocess.check_output(["curl", "-fsSL", "--retry", "3", f"{REPOSITORY}/{path}"])

    for series, abi in PINS:
        embed(read, series, abi, args.destination)
        print(f"Verified exact signed Carabiner package: Alpine {series}, {abi}")

    def read_debian(path):
        if args.debian_repository:
            return (args.debian_repository / path).read_bytes()
        return subprocess.check_output(["curl", "-fsSL", "--retry", "3", f"{DEBIAN_REPOSITORY}/{path}"])

    for abi in DEBIAN_PINS:
        embed_debian(read_debian, abi, args.destination)
        print(f"Verified exact Carabiner Debian 13 package: {abi}")
