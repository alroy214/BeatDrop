#!/usr/bin/env bash
set -euo pipefail
# Android's human-readable -w output prints only the stream text. Raw -r
# is required to obtain the independent terminal instrumentation result code.
# This custom Instrumentation returns exactly one stream Bundle and finishes.
check_raw_result() {
  python3 - "$1" "$2" <<'PY_RESULT'
import pathlib
import sys

marker = sys.argv[1]
allowed = {
    "BEATDROP_DRIVE_SYNC_STORE_PASS",
    "BEATDROP_DRIVE_SYNC_NATIVE_PASS",
    "BEATDROP_MANAGED_DRIVE_PROOF_PASS",
}
if marker not in allowed:
    raise SystemExit("Unexpected Drive proof marker")
data = pathlib.Path(sys.argv[2]).read_bytes().replace(b"\r\n", b"\n")
# Accept only Android raw framing and blank stream separators. Extra status,
# crash/error records, duplicate markers/codes or bare human output all fail.
lines = [line for line in data.split(b"\n") if line != b""]
expected = [
    b"INSTRUMENTATION_RESULT: stream=",
    marker.encode("ascii"),
    b"INSTRUMENTATION_CODE: -1",
]
if lines != expected:
    raise SystemExit("Raw instrumentation result did not contain exactly one successful proof stream and terminal RESULT_OK")
PY_RESULT
}

# Offline parser fixtures use the same production shell check, without adb.
if [[ "${1:-}" == --check-result ]]; then
  [[ "$#" == 3 ]]
  check_raw_result "$2" "$3"
  exit
fi
[[ "$#" == 0 ]]
serial="${ANDROID_SERIAL:-}"
[[ "$serial" == emulator-* ]]
a() { adb -s "$serial" "$@"; }
[[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(a shell getprop ro.build.type | tr -d '\r')" == userdebug ]]
target=com.alroy.beatdrop.managedqr
runner=com.alroy.beatdrop.managedqr.test/com.alroy.beatdrop.ManagedQrProof
# Fail closed rather than overwrite an existing app or test package.
packages="$(a shell pm list packages | tr -d '\r')"
if grep -Fxq "package:$target" <<< "$packages" || grep -Fxq "package:$target.test" <<< "$packages"; then
  echo "::error::Disposable proof package already installed"
  exit 1
fi
# No QR/TLS/camera proof, provider account or live network access.
a shell cmd connectivity airplane-mode enable
[[ "$(a shell settings get global airplane_mode_on | tr -d '\r')" == 1 ]]
a shell svc wifi disable
a shell svc data disable
a install -t app/build/outputs/apk/debug/app-debug.apk
a install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
phase() {
  local phase="$1" marker="$2"
  shift 2
  timeout 150 adb -s "$serial" shell am instrument -w -r \
    -e fixturePhase "$phase" "$@" "$runner" 2>&1 | tee "$RUNNER_TEMP/$phase.txt"
  check_raw_result "$marker" "$RUNNER_TEMP/$phase.txt"
  a shell am force-stop "$target"
}
phase drive_sync_store BEATDROP_DRIVE_SYNC_STORE_PASS
phase drive_sync_native BEATDROP_DRIVE_SYNC_NATIVE_PASS
clip="$(tr -d '\r\n' < tests/fixtures/synthetic-local-share.mp4.b64)"
phase drive_recreate BEATDROP_MANAGED_DRIVE_PROOF_PASS -e fixture "$clip"
echo "BEATDROP_FOCUSED_NATIVE_QA_PASS"
