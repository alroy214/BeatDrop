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
  local phase="$1" expected="$2"
  a shell am force-stop "$PACKAGE"
  a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.SettingsActivity" | tee "xposed-evidence/start-$phase.txt"
  grep -Fq 'Status: ok' "xposed-evidence/start-$phase.txt"
  for attempt in $(seq 1 20); do
    if a shell uiautomator dump /data/local/tmp/beatdrop-xposed.xml >/dev/null &&
       a pull /data/local/tmp/beatdrop-xposed.xml "xposed-evidence/$phase.xml" >/dev/null &&
       grep -Fq "$expected" "xposed-evidence/$phase.xml"; then
      a exec-out screencap -p > "xposed-evidence/$phase.png"
      echo "XPOSED_PHASE_PASS=$phase"
      return 0
    fi
    sleep 2
  done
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
  # Install before scoping/restart so the framework registers the scope
  # for an installed Camera Go, then restart with that scope in place.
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
  # Earlier phases may leave an active event session, which makes the
  # broker refuse a second start. Reset BeatDrop state, then re-grant.
  a shell pm clear "$PACKAGE" >/dev/null || true
  a shell pm grant "$PACKAGE" android.permission.READ_MEDIA_VIDEO
  a shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS
  # pm clear leaves BeatDrop in the stopped state, where its broker
  # provider cannot be reached at all (run 51069011845: every click
  # reached the button, every broker call failed). Launch BeatDrop once,
  # as a real user would have, to clear the stopped state.
  a shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null || true
  sleep 3
  a logcat -c || true
  # Emulator Pixel Launcher / system ANR dialogs repeatedly cover Camera Go
  # and steal window focus (runs 50977158614, 50981880111). Hide error
  # dialogs for this proof phase only; the button, broker and service
  # assertions below are unchanged.
  a shell settings put global hide_error_dialogs 1 || true
  a shell monkey -p com.google.android.apps.cameralite -c android.intent.category.LAUNCHER 1 >/dev/null
  # A tap can land on the preview instead of the button (layout shift while
  # dialogs dismiss); the zoom control then takes the button's slot and the
  # button removes itself. Relaunch Camera Go and try again, bounded.
  local started=false
  for round in 1 2 3; do
  local tapped=false
  for attempt in $(seq 1 90); do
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
button = center(r'content-desc="BeatDrop event mode"')
if button:
    print("button", *button)
elif "isn’t responding" in text or "isn't responding" in text:
    # Known emulator Pixel Launcher ANR dialog can cover Camera Go; Wait
    # keeps the launcher (and the camera behind it) alive.
    wait = center(r'text="Wait"')
    if wait:
        print("dismiss", *wait)
elif "Allow Camera to access" in text or "to take pictures and record video" in text:
    allow = center(r'text="Allow"')
    if allow:
        print("dismiss", *allow)
elif "Android App Compatibility" in text:
    # The ps16k emulator warns that this Camera Go build is not 16 KB
    # aligned and runs it in page-size compatible mode; dismiss once.
    dismiss = center(r'text="Don.t Show Again"') or center(r'text="OK"')
    if dismiss:
        print("dismiss", *dismiss)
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
    if [[ $((attempt % 30)) -eq 0 ]]; then
      echo "CAMERA_GO_RELAUNCHED=true"
      a shell monkey -p com.google.android.apps.cameralite -c android.intent.category.LAUNCHER 1 >/dev/null || true
    fi
    sleep 2
  done
  if [[ "$tapped" != true ]]; then
    echo "CAMERA_GO_PROOF_FAIL=button-not-found"
  else
  echo "CAMERA_GO_BUTTON_TAPPED=true"
  # The launcher ANR dialog can reappear over Camera Go and steal window
  # focus, which makes the button drop its start command fail-closed.
  # Dismiss it and tap again, bounded, until the service actually starts.
  for attempt in $(seq 1 12); do
    if a shell dumpsys activity services "$PACKAGE" 2>/dev/null | grep -Fq EventMonitorService; then
      started=true
      break
    fi
    if a shell uiautomator dump /data/local/tmp/beatdrop-camera-go.xml >/dev/null 2>&1 &&
       a pull /data/local/tmp/beatdrop-camera-go.xml xposed-evidence/camera-go.xml >/dev/null 2>&1; then
      local retry
      retry="$(python3 - xposed-evidence/camera-go.xml <<'PYEOF'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
def center(pattern):
    match = re.search(pattern + r'[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', text)
    if match:
        x1, y1, x2, y2 = map(int, match.groups())
        return (x1 + x2) // 2, (y1 + y2) // 2
    return None
if "isn’t responding" in text or "isn't responding" in text:
    wait = center(r'text="Wait"')
    if wait:
        print("dismiss", *wait)
else:
    button = center(r'content-desc="BeatDrop event mode"')
    if button:
        print("button", *button)
PYEOF
)"
      if [[ "$retry" == dismiss* ]]; then
        echo "CAMERA_GO_DIALOG_DISMISSED=true"
        # shellcheck disable=SC2086
        a shell input tap ${retry#dismiss }
      elif [[ "$retry" == button* && $((attempt % 5)) -eq 0 ]]; then
        echo "CAMERA_GO_BUTTON_RETAPPED=true"
        # shellcheck disable=SC2086
        a shell input tap ${retry#button }
      fi
    fi
    sleep 2
  done
  fi
  if [[ "$started" == true ]]; then break; fi
  echo "CAMERA_GO_ROUND_RETRY=$round"
  a shell am force-stop com.google.android.apps.cameralite || true
  sleep 2
  a shell monkey -p com.google.android.apps.cameralite -c android.intent.category.LAUNCHER 1 >/dev/null || true
  done
  a exec-out screencap -p > xposed-evidence/camera-go.png || true
  a logcat -d -s BeatDropCamera > xposed-evidence/camera-go-log.txt || true
  grep -Fq INSERTED xposed-evidence/camera-go-log.txt
  [[ "$started" == true ]]
  echo "CAMERA_GO_EVENT_STARTED=true"
}

ui_status standard "LSPosed module: not detected."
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
ui_status framework_disabled "LSPosed module: not detected."
cli modules enable "$PACKAGE"
cli scope set "$PACKAGE" "$PACKAGE/0"
cli scope ls "$PACKAGE" | tee xposed-evidence/scope.txt
awk -v pkg="$PACKAGE" '$1==pkg && $2=="0" {ok=1} $1=="system" {bad=1} END{exit !(ok&&!bad)}' xposed-evidence/scope.txt
restart_runtime
server="$(a shell pidof system_server | tr -d '\r')"
[[ -n "$server" ]]
ui_status active "LSPosed module: loaded in BeatDrop."
ui_status process_restart "LSPosed module: loaded in BeatDrop."
[[ "$(a shell pidof system_server | tr -d '\r')" == "$server" ]]
camera_go_proof
cli modules disable "$PACKAGE"
restart_runtime
ui_status disabled "LSPosed module: not detected."
[[ "$(a shell getenforce | tr -d '\r')" == Enforcing ]]
a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.MainActivity" | tee xposed-evidence/standard-restored.txt
grep -Fq 'Status: ok' xposed-evidence/standard-restored.txt
echo "XPOSED_REAL_RUNTIME_VALIDATED=true"
