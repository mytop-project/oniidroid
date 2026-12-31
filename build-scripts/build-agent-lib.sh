#!/usr/bin/env bash
# Builds droidtop's native library (libdroidtop_agent.so; docs/SPEC.md 7o) from native/ for arm64-v8a and
# x86_64 into net-core/agent/jniLibs/, where net-core/build.gradle.kts reads it. It replaced fetching
# droidtop-agent's prebuilt release (mytop-project/tracker#867: each program builds its own scaffold over the
# shared libraries). Needs rustup's aarch64-linux-android and x86_64-linux-android targets and the NDK at
# ANDROID_NDK_HOME; links against API 26, droidtop's minSdk, as droidtop-agent's CI did.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
DEST="$ROOT/net-core/agent/jniLibs"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK}"
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/aarch64-linux-android26-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$bin/x86_64-linux-android26-clang"
export CC_aarch64_linux_android="$bin/aarch64-linux-android26-clang"
export CC_x86_64_linux_android="$bin/x86_64-linux-android26-clang"
export AR_aarch64_linux_android="$bin/llvm-ar"
export AR_x86_64_linux_android="$bin/llvm-ar"
for pair in aarch64-linux-android:arm64-v8a x86_64-linux-android:x86_64; do
    target=${pair%%:*}; abi=${pair#*:}
    mkdir -p "$DEST/$abi"
    # From mytop-sync 0.6.0 on, identity and pairing are the shared libonii-windowcast (mytop-project/tracker#1035):
    # built for this ABI first, linked against, and carried in the APK beside libdroidtop_agent.so. Nothing to
    # build while native/Cargo.lock has no onii-windowcast-sys.
    lib=$(bash "$ROOT/build-scripts/stage-windowcast-lib.sh" "$target")
    rm -f "$DEST/$abi/libonii_windowcast.so"
    if [ -n "$lib" ]; then
        ONII_WINDOWCAST_LIB_DIR="$lib" cargo build --locked --release --manifest-path "$ROOT/native/Cargo.toml" --target "$target"
        cp "$lib/libonii_windowcast.so" "$DEST/$abi/"
    else
        cargo build --locked --release --manifest-path "$ROOT/native/Cargo.toml" --target "$target"
    fi
    cp "$ROOT/native/target/$target/release/libdroidtop_agent.so" "$DEST/$abi/"
done
ls -l "$DEST"/*/*.so
