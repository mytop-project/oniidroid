cd /root/coordination/device
echo "rig-1001 $(date)" > bluestacks.owner
mkdir -p downloads/rig1001 verify-2026-10-01/bs13; cd downloads/rig1001
W=/root/coordination/device/wadb
$W connect 127.0.0.1:5555; $W devices
$W -s 127.0.0.1:5555 shell getprop ro.build.version.release
gh run list -R Droidtop/droidtop -b main -w android-build.yml -L 3 2>&1
gh run list -R Droidtop/enginehost -b main -w build.yml -L 3 2>&1
