#!/usr/bin/env bash
set -euo pipefail
adb install candidate/BeatDrop-candidate.apk
output=$(adb shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity")
printf '%s\n' "$output"
grep -q 'Status: ok' <<< "$output"
adb shell pidof "$PACKAGE" | grep -E '[0-9]+'
python3 scripts/device-local-share.py
