#!/usr/bin/env bash
set -euo pipefail
# Only disposable CI emulators, never a physical or attached personal device.
serial="${ANDROID_SERIAL:-}"
[[ "$serial" == emulator-* ]]
[[ "$(timeout 15 adb devices | awk 'NR>1 && $2=="device"{print $1}')" == "$serial" ]]
[[ "$PACKAGE" == com.alroy.beatdrop || "$PACKAGE" == com.alroy.beatdrop.preview ]]
# Every external call gets a hard limit and a named failure, so a hung adb
# transport fails fast with evidence instead of stalling the whole job (#51).
a() { timeout 120 adb -s "$serial" "$@"; }
prop() { timeout 15 adb -s "$serial" shell getprop "$1" | tr -d '\r'; }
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
    assert set(z.read(root + "scope.list").decode().split()) == {"com.alroy.beatdrop", "com.alroy.beatdrop.preview", "com.google.android.apps.photos", "com.google.android.GoogleCamera", "com.google.android.apps.cameralite", "com.whatsapp", "com.whatsapp.w4b"}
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
  # $2 is the module state Settings must report: loaded or not_detected.
  # The redesigned Settings is a tall ScrollView (language and Appearance
  # cards precede the Setup card) and off-fold children are
  # absent from the uiautomator hierarchy, so polling the first viewport
  # can never see the module line. Scroll-search top-down instead, in
  # page order: Setup heading, then the mode selector. Redesigned
  # Setup (#218) has no mode chip or status bullets: the selector's
  # checked button is the active mode (Xposed when the module is
  # loaded, Regular when it is not, absent an explicit user choice).
  # Seeing the opposite mode checked fails immediately.
  local phase="$1" state="$2" expected forbidden tier forbidden_tier
  case "$state" in
    loaded)
      expected=''
      forbidden='BeatDrop module: not detected — the camera button and Photos link need it'
      tier='text="Xposed"[^>]*checked="true"'
      forbidden_tier='text="Regular"[^>]*checked="true"'
      ;;
    not_detected)
      expected=''
      forbidden='BeatDrop module: loaded'
      tier='text="Regular"[^>]*checked="true"'
      forbidden_tier='text="Xposed"[^>]*checked="true"'
      ;;
    *)
      echo "XPOSED_PHASE_FAIL=$phase unknown-state=$state"
      return 1
      ;;
  esac
  phase_log "ui_status phase=$phase"
  at 30 "force-stop-$phase" shell am force-stop "$PACKAGE" || true
  # A launcher ANR can block the first start; the search loop below owns
  # exact-dialog recovery and relaunch, so a failed first start is
  # evidence, not fatal (#51). Assertions are unchanged.
  start_settings "$phase" || echo "XPOSED_START_NOT_OK phase=$phase (search continues)"
  local size width height
  size="$(at 15 wm-size shell wm size | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1 || true)"
  width="${size%x*}"
  height="${size#*x}"
  if ! [[ "$width" =~ ^[0-9]+$ && "$height" =~ ^[0-9]+$ ]]; then
    echo "XPOSED_PHASE_FAIL=$phase unknown-screen-size=$size"
    capture_failure_evidence "$phase"
    phase_end
    return 1
  fi
  # Fresh activity, so the page starts at the top. Each swipe moves 40%
  # of the actual verified outer viewport, overlapping consecutive dumps.
  # Never scroll an unverified window or start on a color control.
  local stage=heading seen_page=false previous= unchanged=0 signature attempt recoveries=0
  local viewport_key=- color_recoveries=0 color_pending=false last_blocked=
  for attempt in $(seq 1 40); do
    # Remove only this disposable fixture's exact scratch file, so an adb
    # success with a stale remote hierarchy cannot authorize input.
    rm -f "xposed-evidence/$phase.xml"
    if at 15 "clear-dump-$phase" shell rm -f /data/local/tmp/beatdrop-xposed.xml >/dev/null 2>&1 &&
       at 30 "dump-$phase" shell uiautomator dump /data/local/tmp/beatdrop-xposed.xml >/dev/null 2>&1 &&
       at 30 "pull-$phase" pull /data/local/tmp/beatdrop-xposed.xml "xposed-evidence/$phase.xml" >/dev/null 2>&1; then
      # Exact-dialog recovery, bounded per phase (#51): launcher-anr.py
      # only matches the Pixel Launcher ANR dialog, and the focus check
      # confirms it is the foreground window before any tap.
      local close_x close_y point
      if [[ "${GITHUB_ACTIONS:-}" == true && "$recoveries" -lt 3 && "$color_pending" == false ]] &&
         point="$(launcher_anr_close_point "xposed-evidence/$phase.xml")" &&
         read -r close_x close_y <<< "$point" &&
         launcher_anr_focused; then
        recoveries=$((recoveries + 1))
        cp "xposed-evidence/$phase.xml" "xposed-evidence/$phase-launcher-anr-$recoveries.xml"
        echo "XPOSED_EMULATOR_RECOVERY=$phase attempt=$recoveries: Pixel Launcher ANR"
        at 15 "anr-tap-$phase" shell input tap "$close_x" "$close_y" || true
        sleep 2
        start_settings "$phase" "-recovery-$recoveries" ||
          echo "XPOSED_START_NOT_OK phase=$phase recovery=$recoveries (search continues)"
        stage=heading; seen_page=false; previous=; unchanged=0; viewport_key=-
        continue
      fi
      # Capture current focus and classify this same fresh hierarchy before
      # any swipe, opposite-mode failure or success. Only the exact observed
      # Text color modal can receive a single noncommitting Cancel action.
      local decision action viewport sx sy ey
      if ! at 30 "focus-$phase" shell dumpsys window displays > "xposed-evidence/$phase-focus.txt" 2>&1; then
        sleep 1
        continue
      fi
      decision="$(python3 scripts/xposed-settings-ui.py "$PACKAGE" "$width" "$height" "$viewport_key" \
        "xposed-evidence/$phase.xml" "xposed-evidence/$phase-focus.txt")"
      read -r action viewport sx sy ey <<< "$decision"
      case "$action" in
        cancel)
          if [[ "$color_recoveries" == 0 && "$color_pending" == false && "$viewport" =~ ^[0-9]+$ && "$sx" =~ ^[0-9]+$ ]]; then
            color_recoveries=1
            color_pending=true
            cp "xposed-evidence/$phase.xml" "xposed-evidence/$phase-text-color-modal.xml"
            echo "XPOSED_EMULATOR_RECOVERY=$phase: verified Text color Cancel once (no apply)"
            if ! at 15 "color-cancel-$phase" shell input tap "$viewport" "$sx"; then
              capture_failure_evidence "$phase"
              phase_end
              return 1
            fi
          fi
          # No repeat tap, even if cancellation is unconfirmed.
          sleep 1
          continue
          ;;
        settings)
          if [[ "$color_pending" == true ]]; then
            # The Cancel must first yield an actual fresh Settings viewport.
            # Restart only this disposable app's Settings to resume from
            # the top with all original phase assertions still required.
            echo "XPOSED_TEXT_COLOR_DISMISSED=$phase"
            color_pending=false
            if ! at 30 "force-stop-$phase-color-recovery" shell am force-stop "$PACKAGE" ||
               ! start_settings "$phase" "-color-recovery"; then
              capture_failure_evidence "$phase"
              phase_end
              return 1
            fi
            stage=heading; seen_page=false; previous=; unchanged=0; viewport_key=-
            sleep 1
            continue
          fi
          viewport_key="$viewport"
          last_blocked=
          ;;
        *)
          if [[ "$decision" != "$last_blocked" ]]; then
            echo "XPOSED_SETTINGS_INPUT_BLOCKED=$phase $decision"
            last_blocked="$decision"
          fi
          sleep 1
          continue
          ;;
      esac
      if grep -Fq "text=\"$forbidden\"" "xposed-evidence/$phase.xml" ||
         grep -Eq "$forbidden_tier" "xposed-evidence/$phase.xml"; then
        echo "XPOSED_PHASE_FAIL=$phase opposite-module-state"
        cat "xposed-evidence/$phase.xml" || true
        capture_failure_evidence "$phase"
        phase_end
        return 1
      fi
      if grep -Fq 'text="App language"' "xposed-evidence/$phase.xml" ||
         grep -Fq "text=\"Setup\"" "xposed-evidence/$phase.xml"; then
        seen_page=true
      fi
      if [[ "$stage" == heading ]] &&
         grep -Fq "text=\"Setup\"" "xposed-evidence/$phase.xml"; then
        stage=tier
      fi
      if [[ "$stage" == tier ]] &&
         grep -Eq "$tier" "xposed-evidence/$phase.xml"; then
        stage=module
      fi
      if [[ "$stage" == module ]]; then
        at 30 "screencap-$phase" exec-out screencap -p > "xposed-evidence/$phase.png" || true
        echo "XPOSED_PHASE_PASS=$phase recoveries=$recoveries"
        phase_end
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
        capture_failure_evidence "$phase"
        phase_end
        return 1
      fi
      # Coordinates are derived only from the verified viewport and a blank
      # edge. A missing safe edge or failed dump never authorizes a swipe.
      if [[ "$sx" =~ ^[0-9]+$ && "$sy" =~ ^[0-9]+$ && "$ey" =~ ^[0-9]+$ ]]; then
        at 15 "swipe-$phase" shell input swipe "$sx" "$sy" "$sx" "$ey" 400 >/dev/null 2>&1 || true
      else
        echo "XPOSED_PHASE_FAIL=$phase stage=$stage no-safe-scroll-edge"
        capture_failure_evidence "$phase"
        phase_end
        return 1
      fi
    fi
    sleep 1
  done
  echo "XPOSED_PHASE_FAIL=$phase stage=$stage search-exhausted recoveries=$recoveries"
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
  # PROVIDER_ISSUED mode=PERSISTENT, then NOT_ALLOWED hid the button for
  # every persistent poll) fails the gesture check for a reason the
  # proof is not testing. Pin the display awake and unlocked; every
  # button/service/foreground/broker assertion below stays as strict.
  a shell svc power stayon true >/dev/null 2>&1 || true
  a shell settings put system screen_off_timeout 1800000 >/dev/null 2>&1 || true
  a shell settings put secure lock_screen_lock_after_timeout 1800000 >/dev/null 2>&1 || true
  a shell locksettings set-disabled true >/dev/null 2>&1 || true
  echo "screen_off_timeout=$(a shell settings get system screen_off_timeout 2>/dev/null | tr -d '\r')"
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
  # Record button stays disabled without mic/camera/media grants
  # (run 52045543385: "Take a video" enabled=false after three taps).
  for perm in android.permission.CAMERA android.permission.RECORD_AUDIO \
      android.permission.READ_MEDIA_VIDEO android.permission.READ_MEDIA_IMAGES; do
    a shell pm grant com.google.android.apps.cameralite "$perm" >/dev/null 2>&1 || true
  done
  a shell monkey -p com.google.android.apps.cameralite -c android.intent.category.LAUNCHER 1 >/dev/null
  # Before the first native tap, require the actual disposable emulator
  # to be awake, unlocked, and focused on Camera Go. A stale hierarchy can
  # survive a timed-out UiAutomation process, so each sample starts fresh.
  camera_initial_context() {
    local power activities window
    camera_awake=false; camera_unlocked=false; camera_resumed=false; camera_focused=false
    camera_focus_identity=""
    power="$(at 15 camera-initial-power shell dumpsys power 2>/dev/null | tr -d '\r')" || return 1
    activities="$(at 15 camera-initial-activity shell dumpsys activity activities 2>/dev/null | tr -d '\r')" || return 1
    window="$(at 15 camera-initial-window shell dumpsys window displays 2>/dev/null | tr -d '\r')" || return 1
    if grep -Eq '^[[:space:]]*mWakefulness=Awake([[:space:]]|$)' <<< "$power"; then camera_awake=true; fi
    if grep -Eq '(^|[[:space:]])mKeyguardShowing=false([[:space:]]|$)' <<< "$activities" &&
       ! grep -Eq '(^|[[:space:]])m(Keyguard|Aod)Showing=true([[:space:]]|$)' <<< "$activities"; then camera_unlocked=true; fi
    if grep -E 'topResumedActivity|mResumedActivity' <<< "$activities" | grep -Fq 'com.google.android.apps.cameralite/'; then camera_resumed=true; fi
    if grep -E 'mCurrentFocus[[:space:]]*=' <<< "$window" | grep -Fq 'com.google.android.apps.cameralite/'; then camera_focused=true; fi
    camera_focus_identity="$(sed -nE 's/^[[:space:]]*mCurrentFocus[[:space:]]*=[[:space:]]*(Window\{[[:xdigit:]]+ u0 [^}]+\})[[:space:]]*$/\1/p' <<< "$window")"
    [[ "$camera_awake/$camera_unlocked/$camera_resumed/$camera_focused" == true/true/true/true ]]
  }
  camera_compat_context() {
    # Only the Android system window with the actual current focus can
    # authorize this fixture-only dismissal; an arbitrary app's OK cannot.
    camera_initial_context || true
    [[ "$camera_awake/$camera_unlocked/$camera_resumed/$camera_focused" == true/true/true/false ]] || return 1
    [[ -n "$camera_focus_identity" && "$camera_focus_identity" != *$'\n'* ]] || return 1
    local target="$camera_focus_identity" windows
    windows="$(at 15 camera-compat-window-owner shell dumpsys window windows 2>/dev/null | tr -d '\r')" || return 1
    awk -v target="$target" '
      /^[[:space:]]*Window #[0-9]+ Window\{/ { selected=(index($0, " " target ":") != 0); if (selected) count++ }
      selected && /mOwnerUid=1000([[:space:]]|$)/ && /package=android([[:space:]]|$)/ { owner++ }
      END { exit !(count == 1 && owner == 1) }
    ' <<< "$windows" || return 1
    printf '%s\n' "$target"
  }
  camera_initial_sample() {
    local remote=/data/local/tmp/beatdrop-camera-go.xml
    rm -f xposed-evidence/camera-go.xml
    at 10 camera-initial-remove shell rm -f "$remote" >/dev/null 2>&1 || return 1
    at 25 camera-initial-dump shell uiautomator dump "$remote" >/dev/null 2>&1 || return 1
    at 10 camera-initial-pull pull "$remote" xposed-evidence/camera-go.xml >/dev/null 2>&1 || return 1
    python3 - xposed-evidence/camera-go.xml "${1:-camera}" <<'PYEOF'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except (OSError, ET.ParseError):
    sys.exit(1)
if root.tag != "hierarchy":
    sys.exit(1)
nodes = list(root.iter("node"))
if sys.argv[2] == "compat":
    system = [n for n in nodes if n.get("package") == "android"]
    if sum(n.get("text") == "Android App Compatibility" for n in system) != 1:
        sys.exit(1)
    messages = [" ".join(n.get("text", "").split()) for n in system]
    if not any(re.search(r"16 KB[- ]compatible", text) and
               "APK and ELF alignment checks failed" in text for text in messages):
        sys.exit(1)
    buttons = [n for n in nodes if n.get("text") == "OK"]
    if len(buttons) != 1:
        sys.exit(1)
    n = buttons[0]
    if n.get("package") != "android" or not re.fullmatch(r"android:id/button[123]", n.get("resource-id", "")):
        sys.exit(1)
    if any(n.get(k) != v for k, v in {"class": "android.widget.Button", "enabled": "true", "clickable": "true"}.items()):
        sys.exit(1)
elif sys.argv[2] == "camera":
    buttons = [n for n in nodes if n.get("content-desc", "").startswith("BeatDrop event mode:")]
    if len(buttons) != 1:
        sys.exit(1)
    n = buttons[0]
    if any(n.get(k) != v for k, v in {
        "package": "com.google.android.apps.cameralite", "class": "android.widget.ImageButton",
        "content-desc": "BeatDrop event mode: off", "enabled": "true", "clickable": "true",
    }.items()):
        sys.exit(1)
else:
    sys.exit(1)
bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
if not bounds:
    sys.exit(1)
x1, y1, x2, y2 = map(int, bounds.groups())
if x2 <= x1 or y2 <= y1:
    sys.exit(1)
print((x1 + x2) // 2, (y1 + y2) // 2, x1, y1, x2, y2)
PYEOF
  }
  camera_initial_failure() {
    echo "CAMERA_GO_PROOF_FAIL=$1 awake=$camera_awake unlocked=$camera_unlocked resumed=$camera_resumed focused=$camera_focused compat_ok_sent=$compat_dismissed" >&2
    at 15 camera-initial-failure-screenshot exec-out screencap -p > xposed-evidence/camera-go-initial-failure.png || true
  }
  local tapped=false previous="" sample="" deadline=$((SECONDS + 120))
  local camera_awake=false camera_unlocked=false camera_resumed=false camera_focused=false
  local camera_focus_identity="" compat_dismissed=false compat_before="" compat_after=""
  while (( SECONDS < deadline )); do
    # Same already-established CI wake/unlock precondition; never change
    # application lock behavior or pretend a completed unlock.
    at 10 camera-initial-wake shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    at 10 camera-initial-unlock shell wm dismiss-keyguard >/dev/null 2>&1 || true
    if camera_initial_context && sample="$(camera_initial_sample)" && camera_initial_context; then
      if [[ "$sample" == "$previous" ]]; then
        if (( SECONDS >= deadline )); then break; fi
        local x y x1 y1 x2 y2
        read -r x y x1 y1 x2 y2 <<< "$sample"
        echo "CAMERA_GO_INITIAL_READY=true"
        # One actual native tap; never retry after an ambiguous outcome.
        if ! at 15 camera-initial-tap shell input tap "$x" "$y"; then
          camera_initial_failure initial-tap-unconfirmed
          return 1
        fi
        tapped=true
        break
      fi
      previous="$sample"
    elif [[ "$compat_dismissed" == false ]] && compat_before="$(camera_compat_context)" &&
         sample="$(camera_initial_sample compat)" && compat_after="$(camera_compat_context)" &&
         [[ "$compat_before" == "$compat_after" ]]; then
      previous=""
      if (( SECONDS >= deadline )); then break; fi
      local dialog_x dialog_y dx1 dy1 dx2 dy2
      read -r dialog_x dialog_y dx1 dy1 dx2 dy2 <<< "$sample"
      # The pinned Camera Go APK may display the actual Android 16 KB
      # compatibility warning. Dismiss only OK, never Don't Show Again.
      compat_dismissed=true
      if ! at 15 camera-compat-ok shell input tap "$dialog_x" "$dialog_y"; then
        camera_initial_failure compat-ok-unconfirmed
        return 1
      fi
      echo "CAMERA_GO_COMPAT_OK_TAPPED=true"
    else
      previous=""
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
    camera_initial_failure initial-readiness
    return 1
  fi
  if [[ "$started" != true ]]; then
    camera_initial_context || true
    camera_initial_failure service-not-started-after-one-tap
    return 1
  fi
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
  # Proof precondition only (run 52013700943: taps consumed, then the
  # keyguard locked before the long press and the button gate hid it).
  # Wake/unlock immediately before each BeatDrop gesture; no assertion
  # below changes. While awake and unlocked both commands are no-ops,
  # including mid-recording.
  wake_unlock() {
    a shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    a shell wm dismiss-keyguard >/dev/null 2>&1 || true
    sleep 1
  }
  wait_state() {  # $1 = expected, $2 = service yes/no, $3 = attempts
    for attempt in $(seq 1 "${3:-15}"); do
      local found
      found="$(button_state || true)"
      echo "CAMERA_GO_STATE_POLL want=$1/$2 found=${found:-none}" >&2
      if [[ "$found" == "$1 "* ]] && camera_foreground; then
        if [[ "$2" == yes ]] && service_running; then echo "$found"; return 0; fi
        if [[ "$2" == no ]] && ! service_running; then echo "$found"; return 0; fi
      fi
      sleep 2
    done
    # Short waits are gesture retries, not proof failures yet.
    [[ "${3:-15}" -lt 15 ]] && return 1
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
  # Emulator keyguard/display flicker can swallow a synthetic gesture
  # whole (run 52024355389: tap-stop never reached the button, no
  # TOUCH_CONSUMED/TOUCH_IGNORED). Retry the gesture only while the
  # button still shows the pre-gesture state, so a retry can never
  # toggle a gesture that actually landed. Final assertions unchanged.
  gesture_until() {  # $1 tap|long, $2 pre-state, $3 expected, $4 service
    local attempt state coords
    for attempt in 1 2 3; do
      wake_unlock
      state="$(button_state || true)"
      if [[ "$state" == "$3 "* ]]; then wait_state "$3" "$4"; return; fi
      if [[ "$state" == "$2 "* ]]; then
        coords="${state#$2 }"
        if [[ "$1" == long ]]; then
          # shellcheck disable=SC2086
          a shell input swipe $coords $coords 1200
        else
          # shellcheck disable=SC2086
          a shell input tap $coords
        fi
      fi
      if state="$(wait_state "$3" "$4" 4)"; then echo "$state"; return; fi
    done
    wait_state "$3" "$4"
  }
  state="$(wait_state "one video" yes)"
  echo "CAMERA_GO_ONE_VIDEO=true camera_foreground=true"
  state="$(gesture_until tap "one video" "off" no)"
  echo "CAMERA_GO_TAP_STOPPED=true camera_foreground=true"
  state="$(gesture_until long "off" "persistent" yes)"
  echo "CAMERA_GO_LONG_PRESS_PERSISTENT=true camera_foreground=true"
  gesture_until tap "persistent" "off" no >/dev/null
  echo "CAMERA_GO_GESTURES_OK=true"

  # Mid-recording proof: the physical defect was tapping again while
  # filming. Record in Camera Go, tap and long-press BeatDrop during the
  # recording, and require recording + camera foreground throughout.
  find_control() {  # $1 = regex for text/content-desc
    a shell uiautomator dump /data/local/tmp/beatdrop-camera-go.xml >/dev/null 2>&1 || return 1
    a pull /data/local/tmp/beatdrop-camera-go.xml xposed-evidence/camera-go.xml >/dev/null 2>&1 || return 1
    python3 - "$1" xposed-evidence/camera-go.xml <<'PYEOF'
import re, sys
pattern, path = sys.argv[1], sys.argv[2]
text = open(path, encoding="utf-8", errors="replace").read()
for node in re.finditer(r'<node[^>]*>', text):
    tag = node.group(0)
    # text="" precedes content-desc in the dump; check both, or a
    # control labelled only by content-desc ("Take a video") is missed.
    labels = re.findall(r'(?:text|content-desc)="([^"]*)"', tag)
    bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
    if bounds and any(re.search(pattern, label, re.I) for label in labels):
        x1, y1, x2, y2 = map(int, bounds.groups())
        if x2 > x1 and y2 > y1:
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PYEOF
  }
  tap_control() {  # $1 = regex, $2 = label
    local coords=""
    for attempt in $(seq 1 15); do
      coords="$(find_control "$1" || true)"
      [[ -n "$coords" ]] && break
      sleep 2
    done
    if [[ -z "$coords" ]]; then
      echo "CAMERA_GO_PROOF_FAIL=recording-control-$2" >&2
      cat xposed-evidence/camera-go.xml >&2 || true
      return 1
    fi
    # shellcheck disable=SC2086
    a shell input tap $coords
    sleep 2
  }
  recording_active() {
    a shell uiautomator dump /data/local/tmp/beatdrop-camera-go.xml >/dev/null 2>&1 || return 1
    a pull /data/local/tmp/beatdrop-camera-go.xml xposed-evidence/camera-go.xml >/dev/null 2>&1 || return 1
    grep -Eqi 'stop recording|stop video|content-desc="[^"]*recording' xposed-evidence/camera-go.xml \
      || grep -Eq 'text="[0-9]+:[0-9]{2}"' xposed-evidence/camera-go.xml
  }
  tap_control '^Video$|switch to video|video mode' video-mode
  # Retry only while the record control is still offered, so a retry
  # can never stop a recording that actually started. On failure,
  # dump the labels so the recording UI state is in the log.
  recording_started=""
  for attempt in 1 2 3; do
    if recording_active; then recording_started=true; break; fi
    tap_control '^Take a video$|^Record$|start recording|record video' record
    sleep 3
    if recording_active; then recording_started=true; break; fi
  done
  if [[ -z "$recording_started" ]]; then
    echo "CAMERA_GO_PROOF_FAIL=recording-not-active" >&2
    grep -oE '(text|content-desc)="[^"]*"' xposed-evidence/camera-go.xml | sort -u >&2 || true
    exit 1
  fi
  echo "CAMERA_GO_RECORDING_STARTED=true"
  state="$(gesture_until tap "off" "one video" yes)"
  recording_active && camera_foreground
  echo "CAMERA_GO_TAP_MID_RECORDING=true recording=true camera_foreground=true"
  state="$(gesture_until long "one video" "persistent" yes)"
  recording_active && camera_foreground
  echo "CAMERA_GO_LONG_PRESS_MID_RECORDING=true recording=true camera_foreground=true"
  gesture_until tap "persistent" "off" no >/dev/null
  recording_active && camera_foreground
  echo "CAMERA_GO_TAP_AGAIN_MID_RECORDING=true recording=true camera_foreground=true"
  tap_control 'stop recording|stop video|stop taking|^Stop$' stop-recording
  echo "CAMERA_GO_MID_RECORDING_GESTURES_OK=true"
  a exec-out screencap -p > xposed-evidence/camera-go.png || true
  a logcat -d -s BeatDropCamera > xposed-evidence/camera-go-log.txt || true
  cat xposed-evidence/camera-go-log.txt || true
  grep -Fq INSERTED xposed-evidence/camera-go-log.txt
  # No-activity transport: every gesture must arrive over Binder
  # (provider call, or bound-service fallback when package visibility
  # hides the provider), and the legacy broker activity must never
  # launch -- launching it paused Pixel Camera and reset filming on
  # the physical device, which this proof previously missed because
  # it only checked the foreground state after each press. The
  # wait_state polls above already require the camera resumed after
  # every press; these markers prove it was never paused for a broker
  # activity in between.
  for mode in ONE PERSISTENT OFF; do
    grep -Eq "(PROVIDER_ISSUED|BIND_ISSUED) mode=$mode" \
      xposed-evidence/camera-go-log.txt
  done
  grep -Eq "MODE=(ONE|PERSISTENT|OFF) transport=(provider|bind)" \
    xposed-evidence/camera-go-log.txt
  grep -Fq "TOUCH_CONSUMED camera_never_saw_touch=true" xposed-evidence/camera-go-log.txt
  echo "CAMERA_GO_TOUCH_CONSUMED=true"
  if grep -Fq "BROKER_ACTIVITY" xposed-evidence/camera-go-log.txt; then
    echo "CAMERA_GO_PROOF_FAIL=broker-activity-launched" >&2
    return 1
  fi
  echo "CAMERA_GO_NO_ACTIVITY_TRANSPORT=true"
}

# Pure synthetic UI-decision regressions run before the native phase assertions.
python3 scripts/xposed-settings-ui.py --self-test
ui_status standard not_detected
# Pinned Pointify laboratory versions; no production key or physical boot image.
download https://github.com/topjohnwu/Magisk/releases/download/v31.1/Magisk-v31.1.apk "$tmp/magisk.apk" 89cefac0a318afa39fb3880c45c87b036c05bc1ebf02a7a715b7f8d7c26ac6e7
download https://github.com/JingMatrix/Vector/releases/download/v2.2/Vector-v2.2-3080-Debug.zip "$tmp/vector.zip" d0c1bf2ca0f1b32e80eb1979e86316656137ac74dff9fe7d25ab624c83715ad7
clone_magisk
restart_runtime() {
  phase_log "restart_runtime"
  timed 600 build-py-emulator python3 "$tmp/Magisk/build.py" emulator "$tmp/magisk.apk"
  wait_boot
  [[ "$(at 15 getenforce shell getenforce | tr -d '\r')" == Enforcing ]]
  phase_end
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
ui_status framework_disabled not_detected
cli modules enable "$PACKAGE"
cli scope set "$PACKAGE" "$PACKAGE/0"
cli scope ls "$PACKAGE" | tee xposed-evidence/scope.txt
awk -v pkg="$PACKAGE" '$1==pkg && $2=="0" {ok=1} $1=="system" {bad=1} END{exit !(ok&&!bad)}' xposed-evidence/scope.txt
restart_runtime
server="$(at 15 pidof-system-server shell pidof system_server | tr -d '\r')"
[[ -n "$server" ]]
ui_status active loaded
ui_status process_restart loaded
[[ "$(at 15 pidof-system-server shell pidof system_server | tr -d '\r')" == "$server" ]]
# Issue #93 signed-in proof: keep the module enabled so its static-scope
# Photos hook can load when Photos first starts. Default validation
# behavior (camera proof, disable, standard restored) is unchanged.
if [[ "${XPOSED_LEAVE_ENABLED:-}" == 1 ]]; then
  [[ "$(at 15 getenforce shell getenforce | tr -d '\r')" == Enforcing ]]
  echo "XPOSED_LEFT_ENABLED=true"
  echo "XPOSED_REAL_RUNTIME_VALIDATED=true"
  exit 0
fi
camera_go_proof
cli modules disable "$PACKAGE"
restart_runtime
ui_status disabled not_detected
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
