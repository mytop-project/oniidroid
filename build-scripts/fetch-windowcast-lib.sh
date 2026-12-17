#!/usr/bin/env bash
# Puts windowcast's Android library (docs/SPEC.md 7a, "Remote streaming is windowcast's library") into
# app/windowcast-lib/repo/, laid out as a Maven repository that settings.gradle.kts reads, so :app depends on it
# as dev.windowcast:windowcast-android:<version> like any library. The AAR (client-core for arm64-v8a and
# x86_64, the session, decoder, input and sign-in types) is built and attached to each windowcast release by
# mytop-project/windowcast's "Viewer release" workflow; the release tag and the AAR's SHA-256 are app/windowcast.pin.
# The release's own SHA256SUMS-android-library must agree with the pin, and a mismatch in either fails the
# build rather than packaging something else.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
PIN="$ROOT/app/windowcast.pin"
DEST="$ROOT/app/windowcast-lib"
tag=$(sed -n 's/^tag=//p' "$PIN")
sha=$(sed -n 's/^sha256=//p' "$PIN")
: "${tag:?no tag in $PIN}" "${sha:?no sha256 in $PIN}"
version=${tag#v}
aar="windowcast-android-$version.aar"
pom="windowcast-android-$version.pom"
dir="$DEST/repo/dev/windowcast/windowcast-android/$version"
# FIX_LINKS names the fix below; a change to it re-fetches. .pin holds the pin and the SHA-256 of the fixed AAR.
FIX_LINKS=host-soname-1
if [ -f "$DEST/.pin" ] && [ "$(sed -n 1p "$DEST/.pin")" = "$tag $sha $FIX_LINKS" ] \
    && [ -s "$dir/$pom" ] && [ -f "$dir/$aar" ] \
    && printf '%s  %s\n' "$(sed -n 2p "$DEST/.pin")" "$dir/$aar" | sha256sum -c --status; then
    echo "windowcast library $tag already in place"
    exit 0
fi
base="https://github.com/mytop-project/windowcast/releases/download/$tag"
work=$(mktemp -d)
trap 'rm -rf -- "${work:?}"' EXIT
curl -fsSL --retry 5 --retry-delay 10 -o "$work/$aar" "$base/$aar"
curl -fsSL --retry 5 --retry-delay 10 -o "$work/SHA256SUMS-android-library" "$base/SHA256SUMS-android-library"
echo "$sha  $work/$aar" | sha256sum -c -
listed=$(awk -v f="$aar" '$2 == f { print $1 }' "$work/SHA256SUMS-android-library")
if [ "$listed" != "$sha" ]; then
    echo "the release's SHA256SUMS-android-library lists '$listed' for the AAR, the pin says $sha" >&2
    exit 1
fi
# A changed pin writes its version beside any older one; Gradle resolves only the pinned version.
mkdir -p "$dir"
# Windowcast 0.40.0's libwindowcast_host_android.so has no DT_SONAME, so libwindowcast_host_jni.so was linked
# against it by the path on windowcast's build machine (/home/runner/work/windowcast/...), which no device has:
# loading the host side would fail, and scripts/check-native-links.py stops the APK build on it. Until windowcast
# sets the SONAME itself, give the library its SONAME and point the JNI library at it by name. The pinned AAR is
# checked above before this touches it; only these two entries change.
python3 - "$work/$aar" "$dir/$aar" <<'PY'
import os, shutil, subprocess, sys, tempfile, zipfile
src, dst = sys.argv[1], sys.argv[2]
patchelf = shutil.which("patchelf")
if not patchelf:
    sys.exit("fetch-windowcast-lib.sh needs patchelf (apt-get install patchelf)")
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w") as zout, tempfile.TemporaryDirectory() as tmp:
    for info in zin.infolist():
        data = zin.read(info.filename)
        name = os.path.basename(info.filename)
        if info.filename.startswith("jni/") and name in ("libwindowcast_host_android.so", "libwindowcast_host_jni.so"):
            path = os.path.join(tmp, "lib.so")
            with open(path, "wb") as f:
                f.write(data)
            if name == "libwindowcast_host_android.so":
                subprocess.run([patchelf, "--set-soname", name, path], check=True)
            else:
                needed = subprocess.run([patchelf, "--print-needed", path], check=True, capture_output=True, text=True).stdout.split()
                for n in needed:
                    if "/" in n and os.path.basename(n) == "libwindowcast_host_android.so":
                        subprocess.run([patchelf, "--replace-needed", n, "libwindowcast_host_android.so", path], check=True)
            with open(path, "rb") as f:
                data = f.read()
        zout.writestr(info, data)
PY
# The AAR has no dependencies of its own beyond the Kotlin standard library, which droidtop already has.
cat > "$dir/$pom" <<POM
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>dev.windowcast</groupId>
  <artifactId>windowcast-android</artifactId>
  <version>$version</version>
  <packaging>aar</packaging>
</project>
POM
printf '%s\n%s\n' "$tag $sha $FIX_LINKS" "$(sha256sum "$dir/$aar" | cut -d' ' -f1)" > "$DEST/.pin"
find "$DEST" -maxdepth 8 -type f
