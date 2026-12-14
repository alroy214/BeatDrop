#!/usr/bin/env bash
set -euo pipefail
adb install candidate/BeatDrop-candidate.apk
output=$(adb shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity")
printf '%s\n' "$output"
grep -q 'Status: ok' <<< "$output"
adb shell pidof "$PACKAGE" | grep -E '[0-9]+'
adb shell uiautomator dump /sdcard/beatdrop-smoke.xml
adb pull /sdcard/beatdrop-smoke.xml /tmp/beatdrop-smoke.xml
grep -F 'Share marked videos' /tmp/beatdrop-smoke.xml
grep -F 'Backlog' /tmp/beatdrop-smoke.xml
python3 scripts/device-local-share.py
