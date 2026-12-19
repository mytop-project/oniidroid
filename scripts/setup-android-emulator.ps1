# Sets up a hardware-accelerated Android x86_64 emulator on this Windows
# machine, so droidtop can be installed/tested here instead of only on the
# real Retroid Pocket 5 -- freeing the RP5 up for real use, with periodic
# real-device verification passes instead of every single iteration.
#
# Review this before running it. It downloads real software (Android SDK
# command-line tools, platform-tools, emulator, one system image -- a few
# GB total) into $env:LOCALAPPDATA\Android\Sdk (the standard Android
# Studio location, so other tools find it automatically) and creates one
# AVD. It does NOT touch any Windows system/security settings -- this
# machine already has a hypervisor active (confirmed via `systeminfo`,
# needed for WSL2, which this project already uses), so no elevation or
# feature-enabling step should be required. If the emulator reports no
# hardware acceleration when it launches, that's the one thing that would
# need a real Windows-settings change (enabling "Windows Hypervisor
# Platform" in Windows Features) -- not done here since that's a real
# system-setting change, left for you to do if it turns out to be needed.

$ErrorActionPreference = "Stop"

$sdkRoot = "$env:LOCALAPPDATA\Android\Sdk"
$cmdlineToolsBin = "$sdkRoot\cmdline-tools\latest\bin"

if (-not (Test-Path "$cmdlineToolsBin\sdkmanager.bat")) {
    Write-Output "Downloading Android SDK command-line tools..."
    New-Item -ItemType Directory -Force -Path $sdkRoot | Out-Null
    New-Item -ItemType Directory -Force -Path "$sdkRoot\cmdline-tools" | Out-Null
    $zipPath = "$env:TEMP\cmdline-tools.zip"
    Invoke-WebRequest -Uri "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" -OutFile $zipPath
    Expand-Archive -Path $zipPath -DestinationPath "$sdkRoot\cmdline-tools" -Force
    if (Test-Path "$sdkRoot\cmdline-tools\latest") { Remove-Item -Recurse -Force "$sdkRoot\cmdline-tools\latest" }
    Move-Item -Path "$sdkRoot\cmdline-tools\cmdline-tools" -Destination "$sdkRoot\cmdline-tools\latest" -Force
    Remove-Item $zipPath
} else {
    Write-Output "Command-line tools already present, skipping download."
}

# Persist ANDROID_HOME for this user (future PowerShell sessions, and any
# other tool -- e.g. a future Android Studio install -- that looks for it).
[System.Environment]::SetEnvironmentVariable("ANDROID_HOME", $sdkRoot, "User")
[System.Environment]::SetEnvironmentVariable("ANDROID_SDK_ROOT", $sdkRoot, "User")
$env:ANDROID_HOME = $sdkRoot
$env:ANDROID_SDK_ROOT = $sdkRoot
$env:Path = "$cmdlineToolsBin;$sdkRoot\platform-tools;$sdkRoot\emulator;$env:Path"

$sdkmanager = "$cmdlineToolsBin\sdkmanager.bat"
$avdmanager = "$cmdlineToolsBin\avdmanager.bat"

Write-Output "Accepting SDK licenses..."
$licenses = "y`n" * 20
$licenses | & $sdkmanager --sdk_root="$sdkRoot" --licenses | Out-Null

Write-Output "Installing platform-tools, emulator, and an x86_64 system image (API 34, matching droidtop's own CI-built x86_64 target)..."
& $sdkmanager --sdk_root="$sdkRoot" "platform-tools" "emulator" "platforms;android-34" "system-images;android-34;google_apis;x86_64"

$avdName = "droidtop-test"
$avdIni = "$env:USERPROFILE\.android\avd\$avdName.avd"
if (-not (Test-Path $avdIni)) {
    Write-Output "Creating AVD '$avdName'..."
    "no" | & $avdmanager create avd -n $avdName -k "system-images;android-34;google_apis;x86_64" -d "pixel_6" --force
} else {
    Write-Output "AVD '$avdName' already exists, skipping creation."
}

Write-Output ""
Write-Output "Setup complete. To launch the emulator:"
Write-Output "  & `"$sdkRoot\emulator\emulator.exe`" -avd $avdName"
Write-Output ""
Write-Output "Once it boots, confirm it's visible:"
Write-Output "  & `"$sdkRoot\platform-tools\adb.exe`" devices"
Write-Output ""
Write-Output "Then install droidtop's latest build the same way we do on the RP5:"
Write-Output "  gh release download latest --repo bi0shacker001/droidtop --pattern 'droidtop-debug-latest.apk' -O `"$env:TEMP\droidtop-latest.apk`" --clobber"
Write-Output "  & `"$sdkRoot\platform-tools\adb.exe`" install -r `"$env:TEMP\droidtop-latest.apk`""
