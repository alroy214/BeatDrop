#!/usr/bin/env bash
set -euo pipefail
# Only disposable CI emulators, never a physical or attached personal device.
serial="${ANDROID_SERIAL:-}"
[[ "$serial" == emulator-* ]]
[[ "$(timeout 15 adb devices | awk 'NR>1 && $2=="device"{print $1}')" == "$serial" ]]
[[ "$PACKAGE" == com.alroy.beatdrop || "$PACKAGE" == com.alroy.beatdrop.preview ]]
a() { adb -s "$serial" "$@"; }
prop() { timeout 15 adb -s "$serial" shell getprop "$1" | tr -d '\r'; }
# Every external call gets a hard limit and a named failure, so a hung adb
# transport fails fast with evidence instead of stalling the whole job (#51).
timed() {
  local limit="$1" label="$2"; shift 2
  local status=0
  timeout "$limit" "$@" || status=$?
  if [[ "$status" != 0 ]]; then
    echo "XPOSED_CALL_FAILED label=$label limit=${limit}s status=$status" >&2
  fi
  return "$status"
}
at() { local limit="$1" label="$2"; shift 2; timed "$limit" "$label" adb -s "$serial" "$@"; }
phase_log() {
  echo "XPOSED_PHASE_MARKER $(date -u +%H:%M:%S) $*"
  if [[ "${GITHUB_ACTIONS:-}" == true ]]; then echo "::group::$*"; fi
}
phase_end() { if [[ "${GITHUB_ACTIONS:-}" == true ]]; then echo "::endgroup::"; fi; }
[[ "$(prop ro.kernel.qemu)" == 1 ]]
[[ "$(prop ro.build.type)" == userdebug ]]
[[ "$(prop ro.build.version.sdk)" == 37 ]]
[[ "$(prop ro.product.cpu.abi)" == x86_64 ]]
[[ "$(prop ro.product.device)" == emu64xa16k ]]
[[ "$(at 15 getenforce shell getenforce | tr -d '\r')" == Enforcing ]]
export ANDROID_SERIAL="$serial"
tmp="$(mktemp -d)"
mkdir -p xposed-evidence
cleanup() {
  at 30 logcat-crash logcat -b crash -d -t 100 > xposed-evidence/crash.txt 2>&1 || true
  at 30 logcat-runtime logcat -d -t 4000 | grep -Ei 'BeatDrop|Vector|LSPosed|Magisk|Zygisk' > xposed-evidence/runtime.txt || true
  rm -rf "$tmp"
}
trap cleanup EXIT
python3 - candidate/BeatDrop-candidate.apk "$PACKAGE" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    root = "META-INF/xposed/"
    assert z.read(root + "java_init.list").decode().strip() == "com.alroy.beatdrop.xposed.BeatDropModule"
    expected = {"com.alroy.beatdrop", "com.alroy.beatdrop.preview", "com.google.android.apps.photos", "com.google.android.GoogleCamera", "com.whatsapp", "com.whatsapp.w4b"}
    if sys.argv[2] == "com.alroy.beatdrop.preview":
        expected.add("com.google.android.apps.cameralite")
    assert set(z.read(root + "scope.list").decode().split()) == expected
    props = dict(line.split("=", 1) for line in z.read(root + "module.prop").decode().splitlines() if line)
    assert props["minApiVersion"] == props["targetApiVersion"] == "102"
    assert props["staticScope"] == "true"
print("EMBEDDED_APK_METADATA_OK")
PY
root_ready=false
for attempt in $(seq 1 6); do
  if timeout 20 adb -s "$serial" wait-for-device && at 30 adb-root root &&
    timeout 20 adb -s "$serial" wait-for-device && [[ "$(at 15 id-u shell id -u | tr -d '\r')" == 0 ]]; then
    root_ready=true; break
  fi
  sleep 3
done
[[ "$root_ready" == true ]]
launcher_anr_close_point() { python3 scripts/launcher-anr.py "$1"; }
launcher_anr_focused() {
  at 30 dumpsys-window shell dumpsys window displays | tr -d '\r' |
    awk '/mCurrentFocus[[:space:]]*=/ && /Application Not Responding: com\.google\.android\.apps\.nexuslauncher([[:space:]}]|$)/ { found=1 } END { exit !found }'
}
capture_failure_evidence() {
  local phase="$1"
  phase_log "capture failure evidence phase=$phase"
  at 30 "screencap-$phase-failure" exec-out screencap -p > "xposed-evidence/$phase-failure.png" || true
  if at 30 "dump-$phase-failure" shell uiautomator dump /data/local/tmp/beatdrop-xposed.xml >/dev/null; then
    at 30 "pull-$phase-failure" pull /data/local/tmp/beatdrop-xposed.xml "xposed-evidence/$phase-failure.xml" >/dev/null || true
  fi
  at 30 "logcat-$phase-failure" logcat -d -t 2000 > "xposed-evidence/$phase-failure-logcat.txt" 2>&1 || true
  at 30 "dumpsys-$phase-failure" shell dumpsys window displays > "xposed-evidence/$phase-failure-window.txt" 2>&1 || true
  phase_end
}
start_settings() {
  local phase="$1" suffix="${2:-}"
  at 60 "am-start-$phase$suffix" shell am start -W -n "$PACKAGE/com.alroy.beatdrop.SettingsActivity" |
    tee "xposed-evidence/start-$phase$suffix.txt"
  grep -Fq 'Status: ok' "xposed-evidence/start-$phase$suffix.txt"
}
ui_status() {
  local phase="$1" expected="$2"
  phase_log "ui_status phase=$phase"
  at 30 "force-stop-$phase" shell am force-stop "$PACKAGE" || true
  # A launcher ANR can block the first start; the deadline loop below owns
  # recovery and relaunch, so a failed first start is evidence, not fatal.
  start_settings "$phase" || echo "XPOSED_START_NOT_OK phase=$phase (polling continues)"
  local deadline=$((SECONDS + 120)) recoveries=0 last_start=$SECONDS
  local close_x close_y point
  while (( SECONDS < deadline )); do
    if at 30 "dump-$phase" shell uiautomator dump /data/local/tmp/beatdrop-xposed.xml >/dev/null 2>&1 &&
       at 30 "pull-$phase" pull /data/local/tmp/beatdrop-xposed.xml "xposed-evidence/$phase.xml" >/dev/null 2>&1; then
      if grep -Fq "$expected" "xposed-evidence/$phase.xml"; then
        at 30 "screencap-$phase" exec-out screencap -p > "xposed-evidence/$phase.png" || true
        echo "XPOSED_PHASE_PASS=$phase recoveries=$recoveries"
        phase_end
        return 0
      fi
      # Exact-dialog recovery in every phase, bounded per phase (#51).
      # launcher-anr.py only matches the Pixel Launcher ANR dialog, and the
      # focus check confirms it is the foreground window before any tap.
      if [[ "${GITHUB_ACTIONS:-}" == true && "$recoveries" -lt 3 ]] &&
         point="$(launcher_anr_close_point "xposed-evidence/$phase.xml")" &&
         read -r close_x close_y <<< "$point" &&
         launcher_anr_focused; then
        recoveries=$((recoveries + 1))
        cp "xposed-evidence/$phase.xml" "xposed-evidence/$phase-launcher-anr-$recoveries.xml"
        echo "XPOSED_EMULATOR_RECOVERY=$phase attempt=$recoveries: Pixel Launcher ANR"
        at 15 "anr-tap-$phase" shell input tap "$close_x" "$close_y" || true
        sleep 2
        start_settings "$phase" "-recovery-$recoveries" ||
          echo "XPOSED_START_NOT_OK phase=$phase recovery=$recoveries (polling continues)"
        last_start=$SECONDS
        continue
      fi
    fi
    if (( SECONDS - last_start >= 15 )); then
      start_settings "$phase" "-retry" || true
      last_start=$SECONDS
    fi
    sleep 2
  done
  echo "XPOSED_PHASE_FAIL=$phase recoveries=$recoveries deadline=120s" >&2
  cat "xposed-evidence/$phase.xml" || true
  capture_failure_evidence "$phase"
  phase_end
  return 1
}
wait_boot() {
  phase_log "wait_boot"
  local deadline=$((SECONDS + 240))
  while (( SECONDS < deadline )); do
    if [[ "$(prop sys.boot_completed 2>/dev/null || true)" == 1 ]] &&
       [[ "$(prop dev.bootcomplete 2>/dev/null || true)" == 1 ]] &&
       at 10 wait-boot-package shell cmd package list packages android >/dev/null 2>&1 &&
       at 10 wait-boot-activity shell cmd activity get-current-user >/dev/null 2>&1 &&
       [[ -n "$(at 10 wait-boot-system-server shell pidof system_server 2>/dev/null | tr -d '\r')" ]]; then
      phase_log "wait_boot ready"
      phase_end
      return 0
    fi
    sleep 2
  done
  echo "XPOSED_WAIT_BOOT_FAIL deadline=240s" >&2
  phase_end
  return 1
}
download() {
  timed 300 "download-$2" curl --fail --location --retry 3 --retry-all-errors \
    --retry-delay 5 --connect-timeout 20 --max-time 180 --output "$2" "$1"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c -
}
clone_magisk() {
  local attempt
  for attempt in 1 2 3; do
    rm -rf "$tmp/Magisk"
    if timed 180 "clone-magisk-$attempt" git clone --depth 1 --branch v31.1 \
        https://github.com/topjohnwu/Magisk.git "$tmp/Magisk"; then
      return 0
    fi
    echo "XPOSED_CLONE_RETRY attempt=$attempt" >&2
    sleep 5
  done
  return 1
}
ui_status standard "LSPosed module: not detected."
# Pinned Pointify laboratory versions; no production key or physical boot image.
download https://github.com/topjohnwu/Magisk/releases/download/v31.1/Magisk-v31.1.apk "$tmp/magisk.apk" 89cefac0a318afa39fb3880c45c87b036c05bc1ebf02a7a715b7f8d7c26ac6e7
download https://github.com/JingMatrix/Vector/releases/download/v2.2/Vector-v2.2-3080-Debug.zip "$tmp/vector.zip" d0c1bf2ca0f1b32e80eb1979e86316656137ac74dff9fe7d25ab624c83715ad7
clone_magisk
restart_runtime() {
  phase_log "restart_runtime"
  timed 600 build-py-emulator python3 "$tmp/Magisk/build.py" emulator "$tmp/magisk.apk"
  wait_boot
  [[ "$(at 15 getenforce shell getenforce | tr -d '\r')" == Enforcing ]]
}
restart_runtime
at 120 push-vector push "$tmp/vector.zip" /data/local/tmp/beatdrop-vector.zip
at 180 magisk-install-module shell /data/adb/magisk/magisk --install-module /data/local/tmp/beatdrop-vector.zip
at 60 magisk-sqlite-insert shell "/data/adb/magisk/magisk --sqlite \"INSERT OR REPLACE INTO settings (key,value) VALUES ('zygisk',1);\""
at 60 magisk-sqlite-select shell "/data/adb/magisk/magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk';\"" | tr -d '\r' | grep -Eq '(^|[| ])value=1($|[| ])'
restart_runtime
cli() { at 60 "vector-cli-$1" shell sh /data/adb/modules/zygisk_vector/cli "$@"; }
cli status | tee xposed-evidence/vector-status.txt
found=false
deadline=$((SECONDS + 90))
while (( SECONDS < deadline )); do
  if cli modules ls | grep -F "$PACKAGE"; then found=true; break; fi
  sleep 2
done
[[ "$found" == true ]]
ui_status framework_disabled "LSPosed module: not detected."
cli modules enable "$PACKAGE"
cli scope set "$PACKAGE" "$PACKAGE/0"
cli scope ls "$PACKAGE" | tee xposed-evidence/scope.txt
awk -v pkg="$PACKAGE" '$1==pkg && $2=="0" {ok=1} $1=="system" {bad=1} END{exit !(ok&&!bad)}' xposed-evidence/scope.txt
restart_runtime
server="$(at 15 pidof-system-server shell pidof system_server | tr -d '\r')"
[[ -n "$server" ]]
ui_status active "LSPosed module: loaded in BeatDrop."
ui_status process_restart "LSPosed module: loaded in BeatDrop."
[[ "$(at 15 pidof-system-server shell pidof system_server | tr -d '\r')" == "$server" ]]
# Issue #93 signed-in proof: keep the module enabled so its static-scope
# Photos hook can load when Photos first starts. Default validation
# behavior (disable + prove standard mode restored) is unchanged.
if [[ "${XPOSED_LEAVE_ENABLED:-}" == 1 ]]; then
  [[ "$(at 15 getenforce shell getenforce | tr -d '\r')" == Enforcing ]]
  echo "XPOSED_LEFT_ENABLED=true"
  echo "XPOSED_REAL_RUNTIME_VALIDATED=true"
  exit 0
fi
cli modules disable "$PACKAGE"
restart_runtime
ui_status disabled "LSPosed module: not detected."
[[ "$(at 15 getenforce shell getenforce | tr -d '\r')" == Enforcing ]]
# A wedged emulator can leave ActivityManager's -W call blocked until the job
# dies (draft PR #81); bound the probe and capture transport evidence first.
if timeout --kill-after=5s 45s adb -s "$serial" shell am start -W -n \
     "$PACKAGE/com.alroy.beatdrop.MainActivity" 2>&1 | tee xposed-evidence/standard-restored.txt; then
  :
else
  restore_status=${PIPESTATUS[0]}
  echo "XPOSED_CALL_FAILED label=am-start-main limit=45s status=$restore_status" >&2
  timeout --kill-after=2s 8s adb -s "$serial" shell dumpsys window displays 2>&1 |
    grep -E 'mCurrentFocus|mFocusedApp' > xposed-evidence/standard-restored-focus.txt || true
  timeout --kill-after=2s 8s adb -s "$serial" exec-out screencap -p \
    > xposed-evidence/standard-restored.png || rm -f xposed-evidence/standard-restored.png
  timeout --kill-after=2s 8s adb -s "$serial" logcat -d -t 200 \
    > xposed-evidence/standard-restored-logcat.txt 2>&1 || true
  exit "$restore_status"
fi
grep -Fq 'Status: ok' xposed-evidence/standard-restored.txt
echo "XPOSED_REAL_RUNTIME_VALIDATED=true"
