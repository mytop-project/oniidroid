#!/usr/bin/env bash
# Builds libonii-windowcast, the shared library Windowcast's identity and pairing live in (mytop-project/tracker#1035,
# dynamic linking), at the Windowcast commit native/Cargo.lock resolves onii-windowcast-sys to, and prints the folder
# onii-windowcast-sys links against (ONII_WINDOWCAST_LIB_DIR). The native library reaches it through mytop-sync
# from 0.6.0 on; while native/Cargo.lock has no onii-windowcast-sys it prints nothing and stages nothing.
#
#   build-scripts/stage-windowcast-lib.sh            this machine's library (debug), for native/'s tests
#   build-scripts/stage-windowcast-lib.sh <target>   a cross target, such as aarch64-linux-android (release)
#
# For this machine, in GitHub Actions it also sets ONII_WINDOWCAST_LIB_DIR for the steps after it and an rpath so the
# tests find the library. For a target, point ONII_WINDOWCAST_LIB_DIR at the printed folder for that target's build;
# the folder holds libonii_windowcast.so, which the APK carries beside libdroidtop_agent.so.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
target="${1:-}"
rev="$(awk '/^name = "onii-windowcast-sys"$/ { found = 1; next }
    found && /^source = / { if (match($0, /#[0-9a-f]{40}/)) print substr($0, RSTART + 1, 40); exit }
    found && /^\[\[package\]\]/ { exit }' "$root/native/Cargo.lock")"
if [ -z "$rev" ]; then
    echo "stage-windowcast-lib.sh: native/Cargo.lock has no onii-windowcast-sys; nothing to stage" >&2
    exit 0
fi
src="${WINDOWCAST_SRC:-$root/native/target/windowcast-src}"
if [ "$(git -C "$src" rev-parse HEAD 2>/dev/null || true)" != "$rev" ]; then
    rm -rf "$src"
    mkdir -p "$src"
    git -C "$src" init -q
    git -C "$src" fetch -q --depth 1 https://github.com/mytop-project/windowcast "$rev"
    git -C "$src" -c advice.detachedHead=false checkout -q FETCH_HEAD
fi
# Windowcast's own target folder, never the one cargo was told to use for native/.
unset CARGO_TARGET_DIR

if [ -n "$target" ]; then
    (cd "$src" && cargo build --release --target "$target" -p onii-windowcast --lib >&2)
    out="$src/target/$target/release"
    test -f "$out/libonii_windowcast.so"
    echo "$out"
    exit 0
fi

out="$(sh "$src/abi/stage-lib.sh" debug)"
if [ -n "${GITHUB_ENV:-}" ]; then
    echo "ONII_WINDOWCAST_LIB_DIR=$out" >> "$GITHUB_ENV"
    echo "RUSTFLAGS=${RUSTFLAGS:+$RUSTFLAGS }-C link-arg=-Wl,-rpath,$out" >> "$GITHUB_ENV"
fi
echo "$out"
