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
    "3.23": "bf5db8f7f618521dc9ed6bdc6aed46641c870035",
    "3.24": "d9855c551b0ce1581a9b02275b75702260791591",
}
PACKAGE = "mytop-compositor-headless-0.1.0_git20261226-r0.apk"
PINS = {
    ("3.23", "arm64-v8a"): ("aarch64", 17930085763, "9e4be0d0c6b078270390cefdb6766deb3cf7f805571c796041e52bf6b914be88",
                  "7b7af6da8a2b1897e22495f4fa2bc5f53f62c583b3d86ba414fc0fbf2c18904c",
                  "builder-6b300db7.rsa.pub", "5e11b0ab0aa1ca27cee1c643ca689ac0129a785f0b43e5aa550ab21f508ba347"),
    ("3.23", "x86_64"): ("x86_64", 17930140199, "611b63c2bae0695a37992d7fa539c0e16bd6226df48458a9e11fcdd8300c94d6",
               "f5ab797c35756c149ff0108e79014121ee96ad48e57e40972b95bc837103c1ab",
               "builder-6b300dbc.rsa.pub", "dacfd446fa8c5e40c37c55d79c0857584be17f0eb91f3e46079ff08038544c1f"),
    ("3.24", "arm64-v8a"): ("aarch64", 17930711312, "c46f9c12566fcb5811c1d60264375ccdf390bfba2f781cf212221872352d455b",
                  "5f98c9210700c23fdda374501d8f61616b37393a590e3a327da4d1d012b17546",
                  "builder-6b301252.rsa.pub", "0ff08c6717531c7751022df10d3dc2936f966e5f162fbd010d1249897c715a5c"),
    ("3.24", "x86_64"): ("x86_64", 17930990989, "240ae0a3cc1bc86423b6508d1f9002dc74b0593eea77d21ef5540861e69ab2ad",
               "8e25de3d4c7c3ed16e64dffdaaa7f106400896c529bf6618f2adbcc4fc423cf2",
               "builder-6b30124f.rsa.pub", "77d3e81a374712b023d21cf85bb9df186baaa62e3c02cc06f9024a22db29d8f0"),
}

def sha(data):
    return hashlib.sha256(data).hexdigest()

def extract(data, series, abi, destination):
    source = SOURCES[series]
    arch, artifact, archive_sha, package_sha, key, key_sha = PINS[series, abi]
    if sha(data) != archive_sha:
        raise ValueError("Carabiner review artifact digest mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        files = z.namelist()
        expected = {PACKAGE, key, "APKINDEX.tar.gz", "SHA256SUMS", "SOURCE-COMMIT", "SOURCE-SHA256SUMS"}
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
        if manifest[PACKAGE] != package_sha or manifest[key] != key_sha:
            raise ValueError("Wrong package or signing key")
        out = destination / series / abi
        out.mkdir(parents=True, exist_ok=True)
        for name in (PACKAGE, key):
            (out / name).write_bytes(z.read(name))
        (out / "manifest.json").write_text(json.dumps({
            "source": source, "series": series, "arch": arch, "package": PACKAGE,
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
