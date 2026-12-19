#!/usr/bin/env bash
# Issue #93 signed-in proof gate. Runs ONLY inside the manually
# dispatched, environment-protected workflow on main. Secrets arrive
# as env vars; they are never echoed, never traced, never placed on a
# command line (typed into the device via adb shell stdin), and never
# written to disk. No screenshots, artifacts or log uploads: hierarchy
# dumps and logcat are read in memory/temp and deleted, and only a
# generic outcome is printed. Any Google challenge, verification
# prompt or unexpected UI stops the run immediately, without retry.
set -uo pipefail
set +x

fail() { echo "PHOTOS_QA_RESULT=fail"; exit 1; }
stage() { echo "PHOTOS_QA_STAGE=$1"; }

[[ -n "${PHOTOS_QA_EMAIL:-}" && -n "${PHOTOS_QA_PASSWORD:-}" ]] || fail

# Discover the emulator instead of assuming a serial: the runner may
# allocate a different port, and the device may register after this
# script starts. Require exactly one ready emulator, bounded wait.
serial=""
deadline=$((SECONDS + 120))
while (( SECONDS < deadline )); do
  # xposed-runtime.sh additionally requires this to be the only device.
  mapfile -t devices < <(adb devices 2>/dev/null \
    | awk 'NR>1 && $2=="device" {print $1}')
  if (( ${#devices[@]} == 1 )); then serial="${devices[0]}"; break; fi
  if (( ${#devices[@]} > 1 )); then fail; fi
  sleep 2
done
[[ "$serial" == emulator-* ]] || fail
export ANDROID_SERIAL="$serial"
a() { adb -s "$serial" "$@"; }
timeout 60 adb -s "$serial" wait-for-device >/dev/null 2>&1 || fail
deadline=$((SECONDS + 120))
booted=""
while (( SECONDS < deadline )); do
  if [[ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then
    booted=1; break
  fi
  sleep 2
done
[[ -n "$booted" ]] || fail
stage device-ready
tmp="$(mktemp -d)"
cleanup() {
  rm -rf "$tmp" xposed-evidence
  unset PHOTOS_QA_EMAIL PHOTOS_QA_PASSWORD
}
trap cleanup EXIT

# Photos must exist in the image; the API 37 ps16k image may lack it
# (API 35 google_apis has it, but xposed-runtime.sh requires API 37).
a shell pm path com.google.android.apps.photos 2>/dev/null | grep -q '^package:' || fail
stage photos-present

# Install the BeatDrop candidate first: xposed-runtime.sh validates the
# module inside the installed app (android.yml installs it via
# device-smoke.sh before calling the same script; this gate must too).
a install -r candidate/BeatDrop-candidate.apk >/dev/null 2>&1 || fail
stage candidate-installed

# Install Xposed runtime and enable the module, leaving it ENABLED:
# the default validation flow disables the module again at the end,
# which would keep the Photos hook from ever loading. The static
# scope.list already includes Photos. Its evidence directory is
# deleted by cleanup and never uploaded here; on failure only its
# generic phase markers reach the log, never UI dumps or account data.
if ! PACKAGE="${PACKAGE:-com.alroy.beatdrop}" XPOSED_LEAVE_ENABLED=1 \
    bash scripts/xposed-runtime.sh >"$tmp/xposed.log" 2>&1; then
  grep -E '^XPOSED_(PHASE_PASS|PHASE_FAIL|CALL_FAILED|WAIT_BOOT_FAIL|START_NOT_OK|EMULATOR_RECOVERY)' \
    "$tmp/xposed.log" || true
  rm -rf xposed-evidence
  fail
fi
grep -E '^XPOSED_(PHASE_PASS|LEFT_ENABLED)' "$tmp/xposed.log" || true
rm -rf xposed-evidence
stage xposed-ready

dump_ui() {
  a shell uiautomator dump /sdcard/beatdrop-qa-ui.xml >/dev/null 2>&1 || return 1
  a exec-out cat /sdcard/beatdrop-qa-ui.xml > "$tmp/ui.xml" 2>/dev/null
  a shell rm -f /sdcard/beatdrop-qa-ui.xml >/dev/null 2>&1
  [[ -s "$tmp/ui.xml" ]]
}

# Print "x y" center of the first node whose text matches $1, else fail.
tap_text() {
  python3 - "$tmp/ui.xml" "$1" <<'PY' > "$tmp/tap.txt" || return 1
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
needle = sys.argv[2].lower()
for node in re.findall(r"<node[^>]*>", xml):
    text = re.search(r'text="([^"]*)"', node)
    desc = re.search(r'content-desc="([^"]*)"', node)
    label = ((text.group(1) if text else "") + " " +
             (desc.group(1) if desc else "")).lower()
    if needle in label:
        bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if bounds:
            x1, y1, x2, y2 = map(int, bounds.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
else:
    sys.exit(1)
PY
  read -r x y < "$tmp/tap.txt" || return 1
  a shell input tap "$x" "$y" >/dev/null 2>&1
}

ui_contains() { grep -qi -- "$1" "$tmp/ui.xml"; }

# Stop-on-challenge: any of these texts ends the run, no retry.
check_challenge() {
  dump_ui || fail
  for marker in "verify it's you" "verify it’s you" "2-step verification" \
      "captcha" "unusual activity" "couldn't sign you in" \
      "couldn’t sign you in" "try another way" "confirm it's you" \
      "confirm it’s you" "recovery email" "recovery phone"; do
    if ui_contains "$marker"; then fail; fi
  done
}

# Type a secret from the environment via adb shell stdin, so the value
# never appears in any process command line or log.
type_secret() {
  local var_name="$1"
  printf 'input text %s\n' "${!var_name}" | a shell >/dev/null 2>&1
}

wait_for_text() {
  local needle="$1" tries="${2:-30}"
  for _ in $(seq 1 "$tries"); do
    check_challenge
    if ui_contains "$needle"; then return 0; fi
    sleep 2
  done
  return 1
}

# --- Sign in with the disposable test account -------------------------
stage sign-in-start
a shell am start -a android.settings.ADD_ACCOUNT_SETTINGS >/dev/null 2>&1 || fail
wait_for_text "google" 30 || fail
tap_text "google" || fail
wait_for_text "email or phone" 30 || fail
tap_text "email or phone" || fail
type_secret PHOTOS_QA_EMAIL || fail
tap_text "next" || fail
wait_for_text "password" 30 || fail
tap_text "password" || fail
type_secret PHOTOS_QA_PASSWORD || fail
tap_text "next" || fail
# Post-sign-in consent screens vary; accept only known benign prompts,
# anything else is unexpected UI and fails the gate.
for _ in $(seq 1 30); do
  check_challenge
  if ui_contains "i agree"; then tap_text "i agree" || fail; continue; fi
  if ui_contains "accept"; then tap_text "accept" || fail; continue; fi
  if ui_contains "more"; then tap_text "more" || fail; continue; fi
  break
done

stage sign-in-done

# --- Synthetic video in the camera folder -----------------------------
a shell mkdir -p /sdcard/DCIM/Camera >/dev/null 2>&1 || fail
a shell screenrecord --time-limit 3 /sdcard/DCIM/Camera/beatdrop-qa.mp4 \
  >/dev/null 2>&1 || fail
a shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
  -d file:///sdcard/DCIM/Camera/beatdrop-qa.mp4 >/dev/null 2>&1
sleep 3
media_id="$(a shell content query --uri content://media/external/video/media \
  --projection _id:_display_name 2>/dev/null | tr -d '\r' \
  | grep 'beatdrop-qa.mp4' | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -n 1)"
[[ "$media_id" =~ ^[0-9]+$ ]] || fail
expected_uri="content://media/external/video/media/$media_id"
stage video-created

# --- Open Photos, enable backup for the camera folder -----------------
a shell monkey -p com.google.android.apps.photos \
  -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || fail
for _ in $(seq 1 45); do
  check_challenge
  if ui_contains "turn on backup"; then tap_text "turn on backup" || fail; continue; fi
  if ui_contains "back up"; then tap_text "back up" || fail; continue; fi
  if ui_contains "confirm"; then tap_text "confirm" || fail; continue; fi
  if ui_contains "allow"; then tap_text "allow" || fail; continue; fi
  break
done

# --- Bounded wait for the slice-1 hook line for this exact Uri --------
stage backup-wait
# Logcat is read only here and never uploaded; only the generic
# outcome below is printed.
for _ in $(seq 1 150); do
  if a logcat -d 2>/dev/null \
      | grep -F "BeatDrop Photos backup finished" \
      | grep -qF "uri=$expected_uri"; then
    stage hook-matched
    echo "PHOTOS_QA_RESULT=pass"
    exit 0
  fi
  sleep 4
done
fail
