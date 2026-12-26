"""Embed the exact qualified Alpine hosted compositor review package, never a release."""
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

SOURCES = {
    "3.23": "4903146a7fae2e972397b9f003981fdc07035d50",
    "3.24": "22cb30f9ace2951ee26114facb4cd3b213a74d23",
}
PACKAGES = {
    "3.23": "mytop-compositor-headless-0.1.0_git20261226-r1.apk",
    "3.24": "mytop-compositor-headless-0.1.0_git20261226-r2.apk",
}
PINS = {
    ("3.23", "arm64-v8a"): ("aarch64", 17931490754, "c19dbb0570651ea7b1a328e2b876b3a38998e1fd4901b10ea95ec74dc5a68285",
                  "1a49a68db7c4e4e396e32b3b48ff9acbc9b14e44c390a51946e4eb83a75dc943",
                  "builder-6b301632.rsa.pub", "e2c64322e39709c65dbc67735e5d8cff680a0e996816dc6341ebd7f274ed5ff8"),
    ("3.23", "x86_64"): ("x86_64", 17930214099, "371e8c49f0733fd73731747757e6c7e20551141fa155d156b2bbbf5456962583",
               "95d132f1234203d3aba6ca03f31ae774962ff2e277f00c28e20645df3f69c5b0",
               "builder-6b301636.rsa.pub", "83b73070a26e6c247857aaac7cd7d3df7f0f62344ef6f616aa4aa8b489f52745"),
    ("3.24", "arm64-v8a"): ("aarch64", 17936041252, "0013f2548a684cd37379030fba1951ae7cc1b6c35dd4408af104530a65f88022",
                  "bf3259e105699924318d26741f713f68d6ea2f28e1a59bc07b39d9f45ebe026b",
                  "builder-6b302ca4.rsa.pub", "5474b7c7b4d73c6e3c6e3c792d59aa1aa9244ebd6a858e8835bffcb3545c1460"),
    ("3.24", "x86_64"): ("x86_64", 17934804774, "e16fe1d3375ce9c452e8ca27353469154409ce880b94af6c75a5e329da1570a0",
               "a27382893ba3dff0cdef1aae727349ba6a119ba3cf2626bef7646a9be8af9a44",
               "builder-6b302ca3.rsa.pub", "b8a0a9a3ed6e5ff404b32bfeddf279e60cd39aba908ff820986132d1c6fcea4f"),
}

def sha(data):
    return hashlib.sha256(data).hexdigest()

def extract(data, series, abi, destination):
    source = SOURCES[series]
    package = PACKAGES[series]
    arch, artifact, archive_sha, package_sha, key, key_sha = PINS[series, abi]
    if sha(data) != archive_sha:
        raise ValueError("Carabiner review artifact digest mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        files = z.namelist()
        expected = {package, key, "APKINDEX.tar.gz", "SHA256SUMS", "SOURCE-COMMIT", "SOURCE-SHA256SUMS"}
        if set(files) != expected or len(files) != len(expected):
            raise ValueError("Unexpected package artifact contents")
        if z.read("SOURCE-COMMIT").decode().strip() != source:
            raise ValueError("Wrong Carabiner source revision")
        manifest = {}
        for line in z.read("SHA256SUMS").decode().splitlines():
            digest, name = line.split(maxsplit=1)
            name = name.lstrip("*")
            if name in manifest or name not in expected - {"SHA256SUMS"} or not re.fullmatch("[0-9a-f]{64}", digest):
                raise ValueError("Bad artifact manifest")
            manifest[name] = digest
        if set(manifest) != expected - {"SHA256SUMS"}:
            raise ValueError("Incomplete artifact manifest")
        for name, digest in manifest.items():
            if sha(z.read(name)) != digest:
                raise ValueError("Artifact member digest mismatch")
        if manifest[package] != package_sha or manifest[key] != key_sha:
            raise ValueError("Wrong package or signing key")
        out = destination / series / abi
        out.mkdir(parents=True, exist_ok=True)
        for name in (package, key):
            (out / name).write_bytes(z.read(name))
        (out / "manifest.json").write_text(json.dumps({
            "source": source, "series": series, "arch": arch, "package": package,
            "packageSha256": package_sha, "key": key, "keySha256": key_sha,
        }, sort_keys=True) + "\n")

if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument("destination", type=Path)
    parser.add_argument("--archives", type=Path, help="Existing exact ZIPs named after ABI (for local qualification)")
    args = parser.parse_args()
    for (series, abi), (_, artifact, *_rest) in PINS.items():
        if args.archives:
            data = (args.archives / (series + "-" + abi + ".zip")).read_bytes()
        else:
            data = subprocess.check_output([
                "curl", "-fsSL", "--retry", "3", "--config", "-",
                f"https://api.github.com/repos/mytop-project/carabiner/actions/artifacts/{artifact}/zip",
            ], input=('header = "Authorization: Bearer ' + os.environ["GH_TOKEN"] + '"\n').encode())
        extract(data, series, abi, args.destination)
        print(f"Verified exact Carabiner review package: Alpine {series}, {abi}")
