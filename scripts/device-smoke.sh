#!/usr/bin/env bash
set -euo pipefail

capture_smoke_failure() {
    local result=$?
    if (( result == 0 )); then return; fi
    trap - EXIT
    set +e
    [[ "${GITHUB_ACTIONS:-}" == true ]] || exit "$result"
    [[ "$(timeout 5 adb get-serialno 2>/dev/null)" =~ ^emulator-[0-9]+$ ]] || exit "$result"
    local evidence=device-smoke-evidence
    mkdir -p "$evidence"
    timeout 10 adb shell dumpsys window displays >"$evidence/window-focus.txt" 2>&1
    timeout 10 adb shell dumpsys activity activities >"$evidence/activities.txt" 2>&1
    timeout 10 adb exec-out screencap -p >"$evidence/screen.png" 2>/dev/null
    # Preserve the hierarchy that actually failed the existing assertion.
    timeout 10 adb exec-out cat /data/local/tmp/beatdrop-local-share-smoke.xml >"$evidence/last-smoke.xml" 2>/dev/null
    timeout 10 adb logcat -d -t 500 >"$evidence/logcat.txt" 2>&1
    exit "$result"
}
trap capture_smoke_failure EXIT
adb install candidate/BeatDrop-candidate.apk
output=$(adb shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity")
printf '%s\n' "$output"
grep -q 'Status: ok' <<< "$output"
adb shell pidof "$PACKAGE" | grep -E '[0-9]+'
python3 scripts/device-local-share.py
