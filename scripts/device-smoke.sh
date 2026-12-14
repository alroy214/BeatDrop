#!/usr/bin/env bash
set -euo pipefail
if [[ "$FORM" == tablet ]]; then
  adb shell wm size 1600x2560
  adb shell wm density 240
fi
adb install candidate/BeatDrop-candidate.apk
output=$(adb shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity")
printf '%s\n' "$output"
grep -q 'Status: ok' <<< "$output"
adb shell pidof "$PACKAGE" | grep -E '[0-9]+'
adb shell uiautomator dump /sdcard/beatdrop-smoke.xml
adb pull /sdcard/beatdrop-smoke.xml /tmp/beatdrop-smoke.xml
grep -F 'Find matching videos' /tmp/beatdrop-smoke.xml
