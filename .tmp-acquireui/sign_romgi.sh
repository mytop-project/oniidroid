#!/usr/bin/env bash
set -euo pipefail
cd /root/wt-romgi-main
export PLUGIN_SIGNING_KEY=/root/coordination/keys/droidtop-plugins/droidtop-origin-private.pem
bash droidtop_plugin/sign.sh
