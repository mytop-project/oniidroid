#!/usr/bin/env bash
set -euo pipefail
export PATH="/root/flutter-sdk/flutter/bin:$PATH"
export ANDROID_HOME=/opt/android-sdk
export ANDROID_SDK_ROOT=/opt/android-sdk
cd /root/wt-romgi-main
git checkout -- android/app/revision.txt 2>/dev/null || true
bash droidtop_plugin/build.sh
