#!/bin/bash
cd /repos/wt/land-1001

echo "=== review-1001f ==="
git fetch /repos/wt/dc-review-1001f HEAD
git rev-list --reverse $(git merge-base FETCH_HEAD github/main)..FETCH_HEAD

echo "=== orientation-modes ==="
git fetch /repos/wt/orientation-modes HEAD
git rev-list --reverse $(git merge-base FETCH_HEAD github/main)..FETCH_HEAD

echo "=== dc-1001-1212 ==="
git fetch /repos/wt/dc-1001-1212-droidtop-compareversions-brief HEAD
git rev-list --reverse $(git merge-base FETCH_HEAD github/main)..FETCH_HEAD

echo "=== dc-1001-1159 ==="
git fetch /repos/wt/dc-1001-1159-droidtop-fix-brief HEAD
git rev-list --reverse $(git merge-base FETCH_HEAD github/main)..FETCH_HEAD
