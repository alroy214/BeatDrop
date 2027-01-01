#!/usr/bin/env bash
set -euo pipefail
marker=BEATDROP_DRIVE_RECONNECT_LIFECYCLE_PASS
check_raw_result() {
  python3 -I - "$marker" "$1" <<'PY_RESULT'
import pathlib,sys
marker=sys.argv[1].encode("ascii")
data=pathlib.Path(sys.argv[2]).read_bytes().replace(b"\r\n",b"\n")
lines=[line for line in data.split(b"\n") if line != b""]
if lines != [b"INSTRUMENTATION_RESULT: stream=",marker,b"INSTRUMENTATION_CODE: -1"]:
    raise SystemExit("Raw reconnect instrumentation did not report exactly one proof stream and RESULT_OK")
PY_RESULT
}
# Read only account-count headers. Never echo dump contents, account names or identities.
check_account_counts() {
  python3 -I -c '
import re,sys
headers=re.findall(r"(?m)^[ \t]*Accounts:([^\r\n]*)\r?$",sys.stdin.read())
if not headers:
    print("ACCOUNT_PROOF_MISSING")
    raise SystemExit(22)
valid=[re.fullmatch(r"[ \t]*([0-9]+)[ \t]*",h) for h in headers]
if any(m and m.group(1).strip("0") for m in valid):
    print("ACCOUNT_PROOF_NONZERO")
    raise SystemExit(20)
if not all(valid):
    print("ACCOUNT_PROOF_MALFORMED")
    raise SystemExit(21)
print("ACCOUNT_PROOF_ZERO")
'
}
if [[ "${1:-}" == --check-accounts ]]; then
  [[ "$#" == 2 ]]
  check_account_counts < "$2"
  exit
fi
if [[ "${1:-}" == --check-result ]]; then
  [[ "$#" == 2 ]]
  check_raw_result "$2"
  exit
fi
[[ "$#" == 0 ]]
serial="${ANDROID_SERIAL:-}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
a() { adb -s "$serial" "$@"; }
[[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(a shell getprop ro.build.type | tr -d '\r')" == userdebug ]]
target=com.alroy.beatdrop.managedqr
runner=com.alroy.beatdrop.managedqr.test/com.alroy.beatdrop.ManagedQrProof
proof="$RUNNER_TEMP/beatdrop-reconnect-proof"
mkdir -p "$proof"
packages="$(a shell pm list packages | tr -d '\r')"
if grep -Fxq "package:$target" <<< "$packages" || grep -Fxq "package:$target.test" <<< "$packages"; then
  echo "::error::Disposable proof packages already installed"; exit 1
fi
# Airplane mode and no default route; no real account or provider session.
a shell cmd connectivity airplane-mode enable
a shell svc wifi disable
a shell svc data disable
sleep 2
offline_network() {
  [[ "$(a shell settings get global airplane_mode_on | tr -d '\r')" == 1 ]]
  a shell dumpsys connectivity | python3 -I -c 'import re,sys; s=sys.stdin.read(); v=re.findall(r"(?m)^\s*Active default network:\s*(\S+)\s*$",s); assert v==["none"],"Emulator has a default network or no authoritative connectivity marker"'
}
account_probe() {
  local dump
  if ! dump="$(a shell dumpsys account 2>/dev/null)"; then
    echo "ACCOUNT_PROOF_ADB_FAILED"
    return 1
  fi
  printf '%s\n' "$dump" | check_account_counts
}
offline_proof() {
  offline_network
  local rc
  if account_probe; then
    :
  else
    rc=$?
    # Missing account-service headers alone can be a boot-readiness issue.
    # One bounded retry; known nonzero or malformed data fails immediately.
    if [[ "$rc" != 22 ]]; then return 1; fi
    echo "ACCOUNT_PROOF_MISSING_RETRY_ONCE"
    sleep 3
    offline_network
    if ! account_probe; then return 1; fi
  fi
  # Prove network isolation again before any APK install or terminal PASS.
  offline_network
  echo "PASS airplane mode, no default network, zero accounts" | tee -a "$proof/isolation.txt"
}
offline_proof
a install -t app/build/outputs/apk/debug/app-debug.apk
a install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Only this test-specific tag; never dump account, intent, or general system logs.
# Capture continuously and on EXIT before the runner terminates the emulator.
tag=BeatDropRcQA
adb -s "$serial" logcat -v threadtime -T 1 -s "$tag:I" '*:S' > "$proof/reconnect-phases-live.txt" 2>&1 &
log_pid=$!
capture_exit() {
  rc=$?
  trap - EXIT
  kill "$log_pid" 2>/dev/null || true
  wait "$log_pid" 2>/dev/null || true
  timeout 8 adb -s "$serial" logcat -d -v threadtime -s "$tag:I" '*:S' > "$proof/reconnect-phases-final.txt" 2>&1 || true
  timeout 5 adb -s "$serial" shell pidof "$target" > "$proof/reconnect-process.txt" 2>&1 || true
  printf '%s\n' "$rc" > "$proof/reconnect-exit-code.txt"
  # Failures are diagnosable from ordinary job logs even if artifact download is unavailable.
  if (( rc != 0 )); then
    echo "Focused reconnect failure: latest scoped diagnostic lines"
    tail -n 160 "$proof/reconnect-phases-final.txt" || true
  fi
  exit "$rc"
}
trap capture_exit EXIT
# One fixture only. ADB/timeout nonzero and raw terminal RESULT_OK are independent gates.
timeout 360 adb -s "$serial" shell am instrument -w -r \
  -e fixturePhase drive_reconnect_lifecycle "$runner" 2>&1 | tee "$proof/drive_reconnect_lifecycle.txt"
check_raw_result "$proof/drive_reconnect_lifecycle.txt"
a shell am force-stop "$target"
offline_proof
echo "BEATDROP_RECONNECT_FOCUSED_NATIVE_QA_PASS" | tee "$proof/result.txt"
