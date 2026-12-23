#!/usr/bin/env bash
set -euo pipefail
# Only disposable CI emulators, never a physical or attached personal device.
serial="${ANDROID_SERIAL:-}"
[[ "$serial" == emulator-* ]]
[[ "$(adb devices | awk 'NR>1 && $2=="device"{print $1}')" == "$serial" ]]
[[ "$PACKAGE" == com.alroy.beatdrop || "$PACKAGE" == com.alroy.beatdrop.preview ]]
a() { adb -s "$serial" "$@"; }
prop() { a shell getprop "$1" | tr -d '\r'; }
[[ "$(prop ro.kernel.qemu)" == 1 ]]
[[ "$(prop ro.build.type)" == userdebug ]]
[[ "$(prop ro.build.version.sdk)" == 37 ]]
[[ "$(prop ro.product.cpu.abi)" == x86_64 ]]
[[ "$(prop ro.product.device)" == emu64xa16k ]]
[[ "$(a shell getenforce | tr -d '\r')" == Enforcing ]]
export ANDROID_SERIAL="$serial"
tmp="$(mktemp -d)"
mkdir -p xposed-evidence
cleanup() {
  a logcat -b crash -d -t 100 > xposed-evidence/crash.txt 2>&1 || true
  a logcat -d -t 4000 | grep -Ei 'BeatDrop|Vector|LSPosed|Magisk|Zygisk' > xposed-evidence/runtime.txt || true
  rm -rf "$tmp"
}
trap cleanup EXIT
python3 - candidate/BeatDrop-candidate.apk "$PACKAGE" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    root = "META-INF/xposed/"
    assert z.read(root + "java_init.list").decode().strip() == "com.alroy.beatdrop.xposed.BeatDropModule"
    assert set(z.read(root + "scope.list").decode().split()) == {"com.alroy.beatdrop", "com.alroy.beatdrop.preview", "com.google.android.apps.photos", "com.google.android.GoogleCamera", "com.google.android.apps.cameralite", "com.whatsapp", "com.whatsapp.w4b"}
    props = dict(line.split("=", 1) for line in z.read(root + "module.prop").decode().splitlines() if line)
    assert props["minApiVersion"] == props["targetApiVersion"] == "102"
    assert props["staticScope"] == "true"
print("EMBEDDED_APK_METADATA_OK")
PY
root_ready=false
for attempt in $(seq 1 6); do
  if timeout 20 adb -s "$serial" wait-for-device && a root &&
    timeout 20 adb -s "$serial" wait-for-device && [[ "$(a shell id -u | tr -d '\r')" == 0 ]]; then
    root_ready=true; break
  fi
  sleep 3
done
[[ "$root_ready" == true ]]
ui_status() {
  # $2 is the module state Settings must report: loaded or not_detected.
  # The redesigned Settings is a tall ScrollView (language and Appearance
  # cards precede the Capability tier card) and off-fold children are
  # absent from the uiautomator hierarchy, so polling the first viewport
  # can never see the module line. Scroll-search top-down instead, in
  # page order: Capability tier heading, current-tier line, then the
  # exact module status line (strings integration_module_* /
  # tier_current_*; the old "LSPosed module: ..." labels are no longer
  # shown). Seeing the opposite module or tier line fails immediately,
  # so this is stricter than the old single-label poll, not weaker.
  local phase="$1" state="$2" expected forbidden tier forbidden_tier
  case "$state" in
    loaded)
      expected='BeatDrop module: loaded'
      forbidden='BeatDrop module: not detected — the camera button and Photos link need it'
      tier='text="Current tier: Xposed"'
      forbidden_tier='text="Current tier: (Normal \(no root\)|Root)"'
      ;;
    not_detected)
      expected='BeatDrop module: not detected — the camera button and Photos link need it'
      forbidden='BeatDrop module: loaded'
      # Passive root signs (Magisk present) legitimately read as Root.
      tier='text="Current tier: (Normal \(no root\)|Root)"'
      forbidden_tier='text="Current tier: Xposed"'
      ;;
    *)
      echo "XPOSED_PHASE_FAIL=$phase unknown-state=$state"
      return 1
      ;;
  esac
  a shell am force-stop "$PACKAGE"
  a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.SettingsActivity" | tee "xposed-evidence/start-$phase.txt"
  grep -Fq 'Status: ok' "xposed-evidence/start-$phase.txt"
  local size width height
  size="$(a shell wm size | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1 || true)"
  width="${size%x*}"
  height="${size#*x}"
  if ! [[ "$width" =~ ^[0-9]+$ && "$height" =~ ^[0-9]+$ ]]; then
    echo "XPOSED_PHASE_FAIL=$phase unknown-screen-size=$size"
    return 1
  fi
  # Fresh activity, so the page starts at the top. Each swipe moves 40%
  # of the height as a slow drag (no fling), so consecutive viewports
  # overlap and no line can be jumped over between dumps. The swipe
  # stays clear of the bottom navigation bar.
  local stage=heading seen_page=false previous= unchanged=0 signature attempt
  for attempt in $(seq 1 40); do
    if a shell uiautomator dump /data/local/tmp/beatdrop-xposed.xml >/dev/null 2>&1 &&
       a pull /data/local/tmp/beatdrop-xposed.xml "xposed-evidence/$phase.xml" >/dev/null 2>&1; then
      if grep -Fq "text=\"$forbidden\"" "xposed-evidence/$phase.xml" ||
         grep -Eq "$forbidden_tier" "xposed-evidence/$phase.xml"; then
        echo "XPOSED_PHASE_FAIL=$phase opposite-module-state"
        cat "xposed-evidence/$phase.xml" || true
        return 1
      fi
      if grep -Fq 'text="App language"' "xposed-evidence/$phase.xml" ||
         grep -Fq 'text="Capability tier"' "xposed-evidence/$phase.xml"; then
        seen_page=true
      fi
      if [[ "$stage" == heading ]] &&
         grep -Fq 'text="Capability tier"' "xposed-evidence/$phase.xml"; then
        stage=tier
      fi
      if [[ "$stage" == tier ]] &&
         grep -Eq "$tier" "xposed-evidence/$phase.xml"; then
        stage=module
      fi
      if [[ "$stage" == module ]] &&
         grep -Fq "text=\"$expected\"" "xposed-evidence/$phase.xml"; then
        a exec-out screencap -p > "xposed-evidence/$phase.png"
        echo "XPOSED_PHASE_PASS=$phase"
        return 0
      fi
      signature="$(md5sum "xposed-evidence/$phase.xml" | awk '{print $1}')"
      if [[ -n "$previous" && "$signature" == "$previous" ]]; then
        unchanged=$((unchanged + 1))
      else
        unchanged=0
      fi
      previous="$signature"
      # A rendered page whose hierarchy stops changing under swipes is
      # at the bottom: the expected line is not coming, fail fast.
      if [[ "$seen_page" == true && $unchanged -ge 3 ]]; then
        echo "XPOSED_PHASE_FAIL=$phase stage=$stage bottom-of-settings"
        cat "xposed-evidence/$phase.xml" || true
        return 1
      fi
    fi
    a shell input swipe $((width / 2)) $((height * 72 / 100)) \
      $((width / 2)) $((height * 32 / 100)) 400 >/dev/null 2>&1 || true
    sleep 1
  done
  echo "XPOSED_PHASE_FAIL=$phase stage=$stage search-exhausted"
  cat "xposed-evidence/$phase.xml" || true
  return 1
}
wait_boot() {
  for i in $(seq 1 90); do
    if [[ "$(prop sys.boot_completed 2>/dev/null || true)" == 1 ]] && a shell cmd package list packages android >/dev/null 2>&1; then return 0; fi
    sleep 2
  done
  return 1
}
download() {
  curl --fail --location --retry 2 --max-time 120 --output "$2" "$1"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c -
}
# Camera Go is the real-path proof gate, equivalent to Pixel Camera for
# this project. The APK is owner-provided for development and is never
# committed; CI downloads the owner-approved public release asset pinned
# by SHA-256 into candidate/camera-go.apk (or $CAMERA_GO_APK) and its
# identity is pinned again before install. CI sets CAMERA_GO_REQUIRED=1
# so a missing fixture fails the gate instead of skipping silently.
camera_go_proof() {
  local apk="${CAMERA_GO_APK:-candidate/camera-go.apk}"
  if [[ ! -f "$apk" ]]; then
    if [[ "${CAMERA_GO_REQUIRED:-}" == 1 ]]; then
      echo "CAMERA_GO_PROOF_FAIL=no-apk-supplied"
      return 1
    fi
    echo "CAMERA_GO_PROOF_SKIPPED=no-apk-supplied"
    return 0
  fi
  printf '%s  %s\n' d0f2a1f0e412c4866f6dafc42b862568eb826defeca7cecc3833dce708c1a3d0 "$apk" | sha256sum -c -
  a install -r "$apk" | tee xposed-evidence/camera-go-install.txt
  grep -Fq Success xposed-evidence/camera-go-install.txt
  cli scope set "$PACKAGE" "$PACKAGE/0" "com.google.android.apps.cameralite/0"
  cli scope ls "$PACKAGE" | tee xposed-evidence/camera-go-scope.txt
  grep -Fq "com.google.android.apps.cameralite" xposed-evidence/camera-go-scope.txt
  restart_runtime
  for permission in CAMERA RECORD_AUDIO READ_MEDIA_IMAGES READ_MEDIA_VIDEO \
      READ_MEDIA_AUDIO ACCESS_MEDIA_LOCATION POST_NOTIFICATIONS \
      READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
    a shell pm grant com.google.android.apps.cameralite "android.permission.$permission" || true
  done
  # Disposable-emulator precondition, not an assertion change: the broker
  # only trusts an unlocked device and the button hides while the
  # keyguard is locked, so a screen timeout mid-proof (run 51301638398:
  # BROKER_ISSUED mode=PERSISTENT, then NOT_ALLOWED hid the button for
  # every persistent poll) fails the gesture check for a reason the
  # proof is not testing. Pin the display awake and unlocked; every
  # button/service/foreground/broker assertion below stays as strict.
  a shell svc power stayon true >/dev/null 2>&1 || true
  a shell settings put system screen_off_timeout 1800000 >/dev/null 2>&1 || true
  a shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
  a shell wm dismiss-keyguard >/dev/null 2>&1 || true
  # Clean BeatDrop state, re-grant, launch once so it is not stopped.
  a shell pm clear "$PACKAGE" >/dev/null || true
  a shell pm grant "$PACKAGE" android.permission.READ_MEDIA_VIDEO
  a shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS
  a logcat -c || true
  a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity" >/dev/null || true
  sleep 3
  a shell settings put global hide_error_dialogs 1 || true
  a shell monkey -p com.google.android.apps.cameralite -c android.intent.category.LAUNCHER 1 >/dev/null
  # One clean pass: wait for the button (dismissing only the initial
  # system dialogs), tap once, then poll for the service. No retaps,
  # no relaunch rounds: a failure here is the real failure.
  local tapped=false
  for attempt in $(seq 1 60); do
    if a shell uiautomator dump /data/local/tmp/beatdrop-camera-go.xml >/dev/null 2>&1 &&
       a pull /data/local/tmp/beatdrop-camera-go.xml xposed-evidence/camera-go.xml >/dev/null 2>&1; then
      local action
      action="$(python3 - xposed-evidence/camera-go.xml <<'PYEOF'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
def center(pattern):
    match = re.search(pattern + r'[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', text)
    if match:
        x1, y1, x2, y2 = map(int, match.groups())
        return (x1 + x2) // 2, (y1 + y2) // 2
    return None
button = center(r'content-desc="BeatDrop event mode[^"]*"')
if button:
    print("button", *button)
elif "Android App Compatibility" in text:
    dismiss = center(r'text="Don.t Show Again"') or center(r'text="OK"')
    if dismiss:
        print("dismiss", *dismiss)
elif "isn’t responding" in text or "isn't responding" in text:
    wait = center(r'text="Wait"')
    if wait:
        print("dismiss", *wait)
PYEOF
)"
      if [[ "$action" == button* ]]; then
        # shellcheck disable=SC2086
        a shell input tap ${action#button }
        tapped=true
        break
      elif [[ "$action" == dismiss* ]]; then
        echo "CAMERA_GO_DIALOG_DISMISSED=true"
        # shellcheck disable=SC2086
        a shell input tap ${action#dismiss }
      fi
    fi
    if [[ $attempt -eq 30 ]]; then
      # Module scope can miss the first Camera Go process after restart;
      # relaunch the camera once. Still one tap, no rounds.
      echo "CAMERA_GO_RELAUNCHED=true"
      a shell am force-stop com.google.android.apps.cameralite || true
      sleep 2
      a shell monkey -p com.google.android.apps.cameralite -c android.intent.category.LAUNCHER 1 >/dev/null || true
    fi
    sleep 2
  done
  local started=false
  if [[ "$tapped" == true ]]; then
    echo "CAMERA_GO_BUTTON_TAPPED=true"
    for attempt in $(seq 1 15); do
      if a shell dumpsys activity services "$PACKAGE" 2>/dev/null | grep -Fq EventMonitorService; then
        started=true
        break
      fi
      sleep 2
    done
  else
    echo "CAMERA_GO_PROOF_FAIL=button-not-found"
  fi
  [[ "$started" == true ]]
  echo "CAMERA_GO_EVENT_STARTED=true"
  # Gestures and state, one clean pass each: the camera must stay
  # foreground after every press (no BeatDrop pop, filming untouched),
  # short tap toggles one-video then stop, long press is persistent.
  button_state() {
    a shell uiautomator dump /data/local/tmp/beatdrop-camera-go.xml >/dev/null 2>&1 || return 1
    a pull /data/local/tmp/beatdrop-camera-go.xml xposed-evidence/camera-go.xml >/dev/null 2>&1 || return 1
    python3 - xposed-evidence/camera-go.xml <<'PYEOF'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
match = re.search(r'content-desc="BeatDrop event mode: ([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', text)
if match:
    x1, y1, x2, y2 = map(int, match.groups()[1:])
    print(match.group(1), (x1 + x2) // 2, (y1 + y2) // 2)
PYEOF
  }
  camera_foreground() {
    a shell dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity' \
      | grep -Fq com.google.android.apps.cameralite
  }
  service_running() {
    a shell dumpsys activity services "$PACKAGE" 2>/dev/null | grep -Fq EventMonitorService
  }
  wait_state() {  # $1 = expected button state text, $2 = service yes/no
    for attempt in $(seq 1 15); do
      local found
      found="$(button_state || true)"
      echo "CAMERA_GO_STATE_POLL want=$1/$2 found=${found:-none}" >&2
      if [[ "$found" == "$1 "* ]] && camera_foreground; then
        if [[ "$2" == yes ]] && service_running; then echo "$found"; return 0; fi
        if [[ "$2" == no ]] && ! service_running; then echo "$found"; return 0; fi
      fi
      sleep 2
    done
    echo "CAMERA_GO_PROOF_FAIL=state-$1-service-$2" >&2
    # Failure evidence in the log itself: found=none alone cannot tell a
    # locked keyguard / sleeping display from a missing button, and a
    # found button cannot tell a dead service from a backgrounded camera.
    a shell dumpsys power 2>/dev/null | grep -E 'mWakefulness=|mHoldingDisplaySuspendBlocker=' >&2 || true
    a shell dumpsys window policy 2>/dev/null | grep -iE 'keyguard|isStatusBarKeyguard' | head -n 10 >&2 || true
    a shell dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 5 >&2 || true
    a shell dumpsys activity services "$PACKAGE" >&2 || true
    a logcat -d -s BeatDropCamera >&2 || true
    return 1
  }
  state="$(wait_state "one video" yes)"
  echo "CAMERA_GO_ONE_VIDEO=true camera_foreground=true"
  # shellcheck disable=SC2086
  a shell input tap ${state#one video }
  state="$(wait_state "off" no)"
  echo "CAMERA_GO_TAP_STOPPED=true camera_foreground=true"
  # shellcheck disable=SC2086
  a shell input swipe ${state#off } ${state#off } 900
  state="$(wait_state "persistent" yes)"
  echo "CAMERA_GO_LONG_PRESS_PERSISTENT=true camera_foreground=true"
  # shellcheck disable=SC2086
  a shell input tap ${state#persistent }
  wait_state "off" no >/dev/null
  echo "CAMERA_GO_GESTURES_OK=true"
  a exec-out screencap -p > xposed-evidence/camera-go.png || true
  a logcat -d -s BeatDropCamera > xposed-evidence/camera-go-log.txt || true
  cat xposed-evidence/camera-go-log.txt || true
  grep -Fq INSERTED xposed-evidence/camera-go-log.txt
  grep -Fq "BROKER_ISSUED mode=ONE" xposed-evidence/camera-go-log.txt
  grep -Fq "BROKER_ISSUED mode=PERSISTENT" xposed-evidence/camera-go-log.txt
  grep -Fq "BROKER_ISSUED mode=OFF" xposed-evidence/camera-go-log.txt
}

ui_status standard not_detected
# Pinned Pointify laboratory versions; no production key or physical boot image.
download https://github.com/topjohnwu/Magisk/releases/download/v31.1/Magisk-v31.1.apk "$tmp/magisk.apk" 89cefac0a318afa39fb3880c45c87b036c05bc1ebf02a7a715b7f8d7c26ac6e7
download https://github.com/JingMatrix/Vector/releases/download/v2.2/Vector-v2.2-3080-Debug.zip "$tmp/vector.zip" d0c1bf2ca0f1b32e80eb1979e86316656137ac74dff9fe7d25ab624c83715ad7
git clone --depth 1 --branch v31.1 https://github.com/topjohnwu/Magisk.git "$tmp/Magisk"
restart_runtime() {
  python3 "$tmp/Magisk/build.py" emulator "$tmp/magisk.apk"
  wait_boot
  [[ "$(a shell getenforce | tr -d '\r')" == Enforcing ]]
}
restart_runtime
a push "$tmp/vector.zip" /data/local/tmp/beatdrop-vector.zip
a shell /data/adb/magisk/magisk --install-module /data/local/tmp/beatdrop-vector.zip
a shell "/data/adb/magisk/magisk --sqlite \"INSERT OR REPLACE INTO settings (key,value) VALUES ('zygisk',1);\""
a shell "/data/adb/magisk/magisk --sqlite \"SELECT value FROM settings WHERE key='zygisk';\"" | tr -d '\r' | grep -Eq '(^|[| ])value=1($|[| ])'
restart_runtime
cli() { a shell sh /data/adb/modules/zygisk_vector/cli "$@"; }
cli status | tee xposed-evidence/vector-status.txt
found=false
for i in $(seq 1 20); do
  if cli modules ls | grep -F "$PACKAGE"; then found=true; break; fi
  sleep 2
done
[[ "$found" == true ]]
ui_status framework_disabled not_detected
cli modules enable "$PACKAGE"
cli scope set "$PACKAGE" "$PACKAGE/0"
cli scope ls "$PACKAGE" | tee xposed-evidence/scope.txt
awk -v pkg="$PACKAGE" '$1==pkg && $2=="0" {ok=1} $1=="system" {bad=1} END{exit !(ok&&!bad)}' xposed-evidence/scope.txt
restart_runtime
server="$(a shell pidof system_server | tr -d '\r')"
[[ -n "$server" ]]
ui_status active loaded
ui_status process_restart loaded
[[ "$(a shell pidof system_server | tr -d '\r')" == "$server" ]]
camera_go_proof
cli modules disable "$PACKAGE"
restart_runtime
ui_status disabled not_detected
[[ "$(a shell getenforce | tr -d '\r')" == Enforcing ]]
a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity" | tee xposed-evidence/standard-restored.txt
grep -Fq 'Status: ok' xposed-evidence/standard-restored.txt
echo "XPOSED_REAL_RUNTIME_VALIDATED=true"
