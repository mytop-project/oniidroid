#!/bin/sh
# Fetch every vendored source at its pinned commit, as `actions/checkout`
# with `submodules: recursive` used to, minus two nested submodules that no
# longer exist.
#
# vendor/droidspaces is pinned at Droidspaces-OSS eb632432, whose own
# .gitmodules lists external/busybox, external/www (Droidspaces/webui) and
# external/socketd (Droidspaces/socketd). The last two repositories are gone
# from GitHub: a recursive checkout now fails with "fatal: repository
# 'https://github.com/Droidspaces/socketd.git/' not found" and "Failed to
# recurse into submodule path 'vendor/droidspaces'" (Android checks run
# 48821291562, 2026-12-11), so every Android build failed at checkout.
# Droidspaces' Makefile builds neither tree (socketd_bridge.c only compiles
# with ENABLE_SOCKETD_BACKEND=1, which build-vendor-deps.sh never sets, and
# nothing reads external/www), and upstream removed both submodules itself
# in 2026-10. So this marks them not to be updated and fetches everything
# else recursively, external/busybox included.
#
# Each fetch is tried three times, a minute apart: the vendored hosts are not
# all GitHub, and one outage stopped a run before any code was built
# (gitlab.freedesktop.org answered 500 and then 503 for vendor/wayland and
# vendor/wayland-protocols, Android checks run 48837966125, 2026-12-11).
# git's own retry is one immediate second try, which an outage outlasts.
#
# Run from the repository root after a checkout without submodules.
set -eu

fetch() {
  tries=0
  until git submodule update --init "$@" --depth 1 --jobs 8; do
    tries=$((tries + 1))
    if [ "$tries" -ge 3 ]; then
      echo "fetch-submodules: still failing after $tries tries" >&2
      return 1
    fi
    echo "fetch-submodules: try $tries failed, trying again in 60 seconds" >&2
    sleep 60
  done
}

fetch
git -C vendor/droidspaces config submodule.external/www.update none
git -C vendor/droidspaces config submodule.external/socketd.update none
fetch --recursive
