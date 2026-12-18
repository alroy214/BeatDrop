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
  timeout --kill-after=2s 8s adb -s "$serial" logcat -b crash -d -t 100 > xposed-evidence/crash.txt 2>&1 || true
  timeout --kill-after=2s 8s adb -s "$serial" logcat -d -t 4000 |
    grep -Ei 'BeatDrop|Vector|LSPosed|Magisk|Zygisk' > xposed-evidence/runtime.txt || true
  rm -rf "$tmp"
}
trap cleanup EXIT
python3 - candidate/BeatDrop-candidate.apk "$PACKAGE" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    root = "META-INF/xposed/"
    assert z.read(root + "java_init.list").decode().strip() == "com.alroy.beatdrop.xposed.BeatDropModule"
    assert set(z.read(root + "scope.list").decode().split()) == {"com.alroy.beatdrop", "com.alroy.beatdrop.preview", "com.google.android.apps.photos", "com.google.android.GoogleCamera", "com.whatsapp", "com.whatsapp.w4b"}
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
launcher_anr_close_point() {
  python3 - "$1" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

try:
    nodes = list(ET.parse(sys.argv[1]).iter("node"))
except (ET.ParseError, OSError):
    sys.exit(1)

def system_nodes(resource_id, label):
    return [node for node in nodes if node.get("package") == "android"
            and node.get("resource-id") == resource_id and node.get("text") == label]

title = system_nodes("android:id/alertTitle", "Pixel Launcher isn't responding")
close = system_nodes("android:id/aerr_close", "Close app")
if len(title) != 1 or len(close) != 1 or close[0].get("clickable") != "true":
    sys.exit(1)
bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", close[0].get("bounds", ""))
if not bounds:
    sys.exit(1)
x1, y1, x2, y2 = map(int, bounds.groups())
if not (0 <= x1 < x2 <= 10000 and 0 <= y1 < y2 <= 10000):
    sys.exit(1)
print((x1 + x2) // 2, (y1 + y2) // 2)
PY
}
ui_status() {
  local phase="$1" expected="$2"
  a shell am force-stop "$PACKAGE"
  a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.SettingsActivity" | tee "xposed-evidence/start-$phase.txt"
  grep -Fq 'Status: ok' "xposed-evidence/start-$phase.txt"
  local launcher_recovered=false close_x close_y point
  for attempt in $(seq 1 20); do
    if a shell uiautomator dump /data/local/tmp/beatdrop-xposed.xml >/dev/null &&
       a pull /data/local/tmp/beatdrop-xposed.xml "xposed-evidence/$phase.xml" >/dev/null; then
      if grep -Fq "$expected" "xposed-evidence/$phase.xml"; then
        a exec-out screencap -p > "xposed-evidence/$phase.png"
        echo "XPOSED_PHASE_PASS=$phase"
        return 0
      fi
      if [[ ( "$phase" == active || "$phase" == disabled || "$phase" == framework_disabled ) &&
               "${GITHUB_ACTIONS:-}" == true && "$launcher_recovered" == false ]] &&
         point="$(launcher_anr_close_point "xposed-evidence/$phase.xml")" &&
         read -r close_x close_y <<< "$point" &&
         a shell dumpsys window displays | tr -d '\r' |
           awk '/mCurrentFocus[[:space:]]*=/ && /Application Not Responding: com\.google\.android\.apps\.nexuslauncher([[:space:]}]|$)/ { found=1 } END { exit !found }'; then
        launcher_recovered=true
        cp "xposed-evidence/$phase.xml" "xposed-evidence/$phase-launcher-anr.xml"
        echo "XPOSED_EMULATOR_RECOVERY=$phase: Pixel Launcher ANR"
        a shell input tap "$close_x" "$close_y"
        a shell am start -W -n "$PACKAGE/com.alroy.beatdrop.SettingsActivity" |
          tee "xposed-evidence/start-$phase-recovery.txt"
        grep -Fq 'Status: ok' "xposed-evidence/start-$phase-recovery.txt" || return 1
      fi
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
cli modules disable "$PACKAGE"
restart_runtime
ui_status disabled "LSPosed module: not detected."
[[ "$(a shell getenforce | tr -d '\r')" == Enforcing ]]
# A wedged emulator can leave ActivityManager's -W call blocked until the job dies.
# Bound the probe itself and preserve transport evidence before emulator teardown.
if timeout --kill-after=5s 45s adb -s "$serial" shell am start -W -n \
     "$PACKAGE/com.alroy.beatdrop.MainActivity" 2>&1 | tee xposed-evidence/standard-restored.txt; then
  :
else
  restore_status=$?
  echo "Standard restore launch failed: status $restore_status" >&2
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
