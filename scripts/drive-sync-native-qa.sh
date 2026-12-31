#!/usr/bin/env bash
set -euo pipefail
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
  timeout 150 adb -s "$serial" shell am instrument -w \
    -e fixturePhase "$phase" "$@" "$runner" | tr -d '\r' | tee "$RUNNER_TEMP/$phase.txt"
  grep -Fxq "$marker" "$RUNNER_TEMP/$phase.txt"
  grep -Fxq 'INSTRUMENTATION_CODE: -1' "$RUNNER_TEMP/$phase.txt"
  a shell am force-stop "$target"
}
phase drive_sync_store BEATDROP_DRIVE_SYNC_STORE_PASS
phase drive_sync_native BEATDROP_DRIVE_SYNC_NATIVE_PASS
clip="$(tr -d '\r\n' < tests/fixtures/synthetic-local-share.mp4.b64)"
phase drive_recreate BEATDROP_MANAGED_DRIVE_PROOF_PASS -e fixture "$clip"
echo "BEATDROP_FOCUSED_NATIVE_QA_PASS"
