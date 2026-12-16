#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
apk=$(realpath "${1:?Provide a separately built unminified BeatDrop Preview debug APK}")
sdk="${ANDROID_HOME:?}/platforms/android-35/android.jar"
tools="$ANDROID_HOME/build-tools/35.0.0"
src="$root/tests/device-drive"
[[ "$(adb get-serialno)" =~ ^emulator-[0-9]+$ ]]
badging=$("$tools/aapt2" dump badging "$apk")
grep -F "package: name='com.alroy.beatdrop.preview'" <<< "$badging"
grep -q application-debuggable <<< "$badging"
installed_paths=$(adb shell pm path com.alroy.beatdrop.preview || true)
! grep -q '^package:' <<< "$installed_paths"
work=$(mktemp -d)
trap 'adb uninstall com.alroy.beatdrop.driveproof >/dev/null 2>&1 || true; adb uninstall com.alroy.beatdrop.preview >/dev/null 2>&1 || true; rm -rf "$work"' EXIT
cd "$work"
javac --release 17 -classpath "$sdk" -d . "$src/DriveProof.java"
"$tools/d8" --lib "$sdk" --min-api 33 --output . com/alroy/beatdrop/driveproof/*.class
"$tools/aapt2" link -I "$sdk" --manifest "$src/AndroidManifest.xml" -o unsigned.apk
zip -q -0 unsigned.apk classes.dex
"$tools/zipalign" -f 4 unsigned.apk aligned.apk
"$tools/apksigner" sign --ks "${BEATDROP_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}" \
  --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out proof.apk aligned.apk
for file in "$apk" proof.apk; do
  "$tools/apksigner" verify --print-certs "$file" | grep -F 'Signer #1 certificate SHA-256 digest:' >> certs
done
test "$(sort -u certs | wc -l)" -eq 1
adb install "$apk"
adb install proof.apk
fixture=$(tr -d '\n\r' < "$root/tests/fixtures/synthetic-local-share.mp4.b64")
adb shell am instrument -w -e fixture "$fixture" com.alroy.beatdrop.driveproof/.DriveProof | tee result
grep -Fxq BEATDROP_DRIVE_PROOF_PASS result
