set -eu
W=$(/root/coordination/wtnew droidtop ops-hf)
cd "$W"; echo $W
git remote -v | head -2
git fetch github -q
git log --oneline -3 github/main
git fetch /repos/wt/fdroid-fix e48e14fb8e7be8985fc224d42da2d69311abb652
git cherry-pick e48e14fb8e7be8985fc224d42da2d69311abb652
git log --oneline -3
git show --stat HEAD | tail -5
/root/coordination/bin/mark agents ops busy "landing fdroid-fix hotfix" --ttl 1800 || true
git checkout -q -b ci/batch-fdroidfix
git push github ci/batch-fdroidfix
gh workflow list -R Droidtop/droidtop
