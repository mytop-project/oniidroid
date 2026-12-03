#!/usr/bin/env bash
# Run from the checkout root. Include relative paths as well as file contents.
set -euo pipefail
find "$@" -type f -print0 |
    LC_ALL=C sort -z |
    xargs -0 -r sha256sum --zero -- |
    sha256sum |
    cut -d ' ' -f 1
