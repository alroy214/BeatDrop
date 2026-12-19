#!/usr/bin/env bash
set -euo pipefail
# Hard limits with named failures so a hung adb call cannot stall the job (#51).
timeout 180 adb install candidate/BeatDrop-candidate.apk ||
  { echo "DEVICE_SMOKE_CALL_FAILED label=adb-install limit=180s" >&2; exit 1; }
output=$(timeout 60 adb shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity") ||
  { echo "DEVICE_SMOKE_CALL_FAILED label=am-start-main limit=60s" >&2; exit 1; }
printf '%s\n' "$output"
grep -q 'Status: ok' <<< "$output"
timeout 15 adb shell pidof "$PACKAGE" | grep -E '[0-9]+'
python3 scripts/device-local-share.py
