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

# Generic failure code only: never UI text, account data or secrets.
fail() { echo "PHOTOS_QA_FAIL=${1:-unspecified}"; echo "PHOTOS_QA_RESULT=fail"; exit 1; }
stage() { echo "PHOTOS_QA_STAGE=$1"; }

[[ -n "${PHOTOS_QA_EMAIL:-}" && -n "${PHOTOS_QA_PASSWORD:-}" ]] || fail secrets-missing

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
  if (( ${#devices[@]} > 1 )); then fail multiple-devices; fi
  sleep 2
done
[[ "$serial" == emulator-* ]] || fail device-not-found
export ANDROID_SERIAL="$serial"
a() { adb -s "$serial" "$@"; }
timeout 60 adb -s "$serial" wait-for-device >/dev/null 2>&1 || fail device-not-found
deadline=$((SECONDS + 120))
booted=""
while (( SECONDS < deadline )); do
  if [[ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then
    booted=1; break
  fi
  sleep 2
done
[[ -n "$booted" ]] || fail boot-timeout
stage device-ready
tmp="$(mktemp -d)"
cleanup() {
  rm -rf "$tmp" xposed-evidence
  unset PHOTOS_QA_EMAIL PHOTOS_QA_PASSWORD
}
trap cleanup EXIT

# Photos must exist in the image; the API 37 ps16k image may lack it
# (API 35 google_apis has it, but xposed-runtime.sh requires API 37).
a shell pm path com.google.android.apps.photos 2>/dev/null | grep -q '^package:' || fail photos-absent
stage photos-present

# Install the BeatDrop candidate first: xposed-runtime.sh validates the
# module inside the installed app (android.yml installs it via
# device-smoke.sh before calling the same script; this gate must too).
a install -r candidate/BeatDrop-candidate.apk >/dev/null 2>&1 || fail candidate-install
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
  fail xposed-runtime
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

# Match only visible text/content-desc labels, never package names,
# resource ids or other hierarchy attributes: a raw grep for "google"
# or "password" matches attributes on almost every screen and made
# the waits return before the real screen had rendered.
ui_contains() {
  python3 - "$tmp/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
needle = sys.argv[2].lower()
for node in re.findall(r"<node[^>]*>", xml):
    for attr in ("text", "content-desc"):
        m = re.search(attr + r'="([^"]*)"', node)
        if m and needle in m.group(1).lower():
            sys.exit(0)
sys.exit(1)
PY
}

ui_exact() {
  python3 - "$tmp/ui.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
needle = sys.argv[2].lower()
for node in re.findall(r"<node[^>]*>", xml):
    for attr in ("text", "content-desc"):
        m = re.search(attr + r'="([^"]*)"', node)
        if m and m.group(1).strip().lower() == needle:
            sys.exit(0)
sys.exit(1)
PY
}

# Tap the center of the node whose label matches $1, else fail. The
# hierarchy is re-dumped first: typing shifts the layout (keyboard),
# so coordinates from an earlier dump tap the wrong place. Exact
# labels win over substring matches, so "allow" never taps
# "Don't allow" and "google" never taps a longer label; substring
# candidates with a negation are never tapped at all.
tap_text() {
  dump_ui || return 1
  python3 - "$tmp/ui.xml" "$1" <<'PY' > "$tmp/tap.txt" || return 1
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
needle = sys.argv[2].lower()
exact, partial = [], []
for node in re.findall(r"<node[^>]*>", xml):
    labels = []
    for attr in ("text", "content-desc"):
        m = re.search(attr + r'="([^"]*)"', node)
        if m and m.group(1).strip():
            labels.append(m.group(1).strip().lower())
    bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not labels or not bounds:
        continue
    x1, y1, x2, y2 = map(int, bounds.groups())
    if x2 <= x1 or y2 <= y1:
        continue
    center = ((x1 + x2) // 2, (y1 + y2) // 2)
    clickable = 'clickable="true"' in node
    for label in labels:
        if label == needle:
            exact.append((not clickable, center))
        elif needle in label and "n't" not in label \
                and not label.startswith(("no ", "not ", "never ")):
            partial.append((not clickable, center))
for candidates in (exact, partial):
    if candidates:
        candidates.sort(key=lambda c: c[0])
        print(*candidates[0][1])
        break
else:
    sys.exit(1)
PY
  read -r x y < "$tmp/tap.txt" || return 1
  a shell input tap "$x" "$y" >/dev/null 2>&1
}

# Stop-on-challenge: any of these labels ends the run, no retry. The
# generic code distinguishes a Google challenge from a UI mismatch
# without printing any UI text.
check_challenge() {
  dump_ui || fail ui-dump
  for marker in "verify it's you" "verify it’s you" "2-step verification" \
      "captcha" "unusual activity" "couldn't sign you in" \
      "couldn’t sign you in" "try another way" "confirm it's you" \
      "confirm it’s you" "recovery email" "recovery phone" \
      "verify your identity" "account recovery" "suspicious sign-in" \
      "sign-in was blocked" "may not be secure" \
      "confirm your recovery"; do
    if ui_contains "$marker"; then fail challenge-detected; fi
  done
}

# A rejected credential is not a challenge and not a UI mismatch;
# report it generically so the chain stops for a decision instead of
# retyping the same secret.
check_rejected() {
  for marker in "wrong password" "couldn't find your google account" \
      "couldn’t find your google account" "enter a valid email" \
      "password is incorrect" "account has been disabled"; do
    if ui_contains "$marker"; then fail sign-in-rejected; fi
  done
}

# Type a secret from the environment via adb shell stdin, so the value
# never appears in any process command line or log. Encode for the
# device `input text` command (% first, then space as %s) and
# single-quote for the device shell, so punctuation in the secret is
# typed literally instead of being parsed by either layer.
type_secret() {
  local var_name="$1"
  local value="${!var_name}"
  value="${value//%/%%}"
  value="${value// /%s}"
  value="${value//\'/\'\\\'\'}"
  printf "input text '%s'\n" "$value" | a shell >/dev/null 2>&1
}

hide_keyboard() {
  a shell input keyevent 111 >/dev/null 2>&1 || true
  sleep 1
}

wait_for_text() {
  local needle="$1" tries="${2:-30}"
  for _ in $(seq 1 "$tries"); do
    check_challenge
    check_rejected
    if ui_contains "$needle"; then return 0; fi
    sleep 2
  done
  return 1
}

# The sign-in field label varies across GMS/Android versions (run
# 50566728465 reached the account list, tapped Google, and then no
# "email or phone" label ever appeared), so detect and tap the text
# field itself by class instead of depending on one label wording.
ui_has_edittext() {
  grep -qE 'class="android\.widget\.(EditText|AutoCompleteTextView)"' \
    "$tmp/ui.xml"
}

tap_edittext() {
  dump_ui || return 1
  python3 - "$tmp/ui.xml" <<'PYEOF' > "$tmp/tap.txt" || return 1
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for node in re.findall(r"<node[^>]*>", xml):
    if 'class="android.widget.EditText"' not in node \
            and 'class="android.widget.AutoCompleteTextView"' not in node:
        continue
    bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not bounds:
        continue
    x1, y1, x2, y2 = map(int, bounds.groups())
    if x2 <= x1 or y2 <= y1:
        continue
    print((x1 + x2) // 2, (y1 + y2) // 2)
    break
else:
    sys.exit(1)
PYEOF
  read -r x y < "$tmp/tap.txt" || return 1
  a shell input tap "$x" "$y" >/dev/null 2>&1
}

# Run 50674004956 timed out on a sparse WebView sign-in surface
# (sign-in,phone,account,webview,button,nodes-15,clickable-1): no
# EditText and no known field label ever appeared in three minutes,
# so the form inside the WebView is not exposed to uiautomator.
# The bounded fallbacks below tap the WebView at field height to
# focus its field, type the identifier there, and tap the only
# clickable node; challenge/rejected checks in the wait loop
# still run before and after every fallback.
ui_has_webview() {
  grep -qE 'class="[^"]*\.WebView"' "$tmp/ui.xml"
}

tap_sole_clickable() {
  dump_ui || return 1
  python3 - "$tmp/ui.xml" <<'PYEOF' > "$tmp/tap.txt" || return 1
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
centers = []
for node in re.findall(r"<node[^>]*>", xml):
    if 'clickable="true"' not in node:
        continue
    bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not bounds:
        continue
    x1, y1, x2, y2 = map(int, bounds.groups())
    if x2 <= x1 or y2 <= y1:
        continue
    centers.append(((x1 + x2) // 2, (y1 + y2) // 2))
if len(centers) != 1:
    sys.exit(1)
print(*centers[0])
PYEOF
  read -r x y < "$tmp/tap.txt" || return 1
  a shell input tap "$x" "$y" >/dev/null 2>&1
}

# Boolean only, never prints UI text: does an exposed EditText hold
# an email-shaped value (contains "@")? A placeholder label such as
# "Email or phone" does not, so this distinguishes "the blind-typed
# identifier landed in the field" from "it went nowhere" without
# ever reading the value into the log.
edittext_has_email() {
  python3 - "$tmp/ui.xml" <<'PYEOF'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for node in re.findall(r"<node[^>]*>", xml):
    if 'class="android.widget.EditText"' not in node \
            and 'class="android.widget.AutoCompleteTextView"' not in node:
        continue
    m = re.search(r'text="([^"]*)"', node)
    if m and "@" in m.group(1):
        sys.exit(0)
sys.exit(1)
PYEOF
}

tap_webview_center() {
  dump_ui || return 1
  python3 - "$tmp/ui.xml" <<'PYEOF' > "$tmp/tap.txt" || return 1
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
best = None
for node in re.findall(r"<node[^>]*>", xml):
    cls = re.search(r'class="([^"]*)"', node)
    if not cls or not cls.group(1).endswith(".WebView"):
        continue
    bounds = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not bounds:
        continue
    x1, y1, x2, y2 = map(int, bounds.groups())
    if x2 <= x1 or y2 <= y1:
        continue
    area = (x2 - x1) * (y2 - y1)
    if best is None or area > best[0]:
        best = (area, (x1 + x2) // 2, y1 + (y2 - y1) * 2 // 5)
if best is None:
    sys.exit(1)
print(best[1], best[2])
PYEOF
  read -r x y < "$tmp/tap.txt" || return 1
  a shell input tap "$x" "$y" >/dev/null 2>&1
}

# Generic screen fingerprint for a timeout: presence of known benign
# labels only, never free UI text, account data or secrets. This
# distinguishes "still on the account list" from "an intermediate
# screen we do not handle" without printing the hierarchy.
report_screen() {
  dump_ui || return 0
  local found=""
  local label
  for label in "google" "add account" "sign in" "email or phone" \
      "use your google account" "forgot email" "create account" \
      "checking info" "just a sec" "welcome" "get started" \
      "continue" "next" "password" "forgot password" \
      "use another account" "add another account" \
      "use a different account" "choose an account" \
      "select an account" "sign in with google" "google account" \
      "enter your email" "email address" "email" "phone" \
      "username" "loading" "please wait" "signing in" "checking" \
      "set up" "skip" "cancel" "allow" "not now" "to continue" \
      "account" "phone number" "enter your phone" "use your phone" \
      "passkey" "qr code" "scan" "another device" "security key" \
      "try again" "more options" "help" "privacy" "terms" \
      "learn more" "forgot" "verification" "enter code" \
      "get a code" "text message" "notification" "check your" \
      "waiting" "resend" "show password" "not you" \
      "switch account" "already signed" "new account" "finish" \
      "agree" "decline" "sync" "backup" "photos" "guest" \
      "computer" "identifier" "recovery" "confirm" "done" \
      "yes" "manage" "personal info"; do
    if ui_contains "$label"; then
      found="${found:+$found,}$(echo "$label" | tr ' ' '-')"
    fi
  done
  if ui_has_edittext; then found="${found:+$found,}edittext"; fi
  # Structural fingerprint, still generic only: which known widget
  # classes are present and how many nodes/clickables the hierarchy
  # has. Run 50614752879 timed out fingerprinted only "sign-in", so
  # the next timeout must distinguish a sparse loading/WebView
  # surface from a rendered form whose labels we do not know yet.
  local cls
  for cls in WebView ProgressBar Button ImageView ScrollView \
      RecyclerView; do
    if grep -qE "class=\"[^\"]*\.$cls\"" "$tmp/ui.xml"; then
      found="${found:+$found,}$(echo "$cls" | tr 'A-Z' 'a-z')"
    fi
  done
  local nodes clickables
  nodes=$(grep -o '<node ' "$tmp/ui.xml" | wc -l)
  clickables=$(grep -o 'clickable="true"' "$tmp/ui.xml" | wc -l)
  nodes=${nodes//[[:space:]]/}
  clickables=${clickables//[[:space:]]/}
  found="${found:+$found,}nodes-$nodes,clickable-$clickables"
  # Layout fractions for the WebView/button/clickable nodes and the
  # focused class suffix, still generic: this distinguishes a
  # full-screen WebView form from a small embedded surface and
  # shows where its only action sits, without any UI text.
  local layout
  layout=$(python3 - "$tmp/ui.xml" <<'PYEOF'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
nodes = re.findall(r"<node[^>]*>", xml)
def bounds(node):
    m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    return tuple(map(int, m.groups())) if m else None
width = height = 0
for node in nodes:
    b = bounds(node)
    if b:
        width = max(width, b[2]); height = max(height, b[3])
parts = []
if width and height:
    def frac(tag, b):
        return "%s-%d-%d-%d-%d" % (tag, b[0]*100//width, b[1]*100//height,
                                   b[2]*100//width, b[3]*100//height)
    for tag, suffix in (("wv", ".WebView"), ("btn", ".Button")):
        cands = [bounds(n) for n in nodes
                 if (re.search(r'class="([^"]*)"', n) or [None, ""])[1].endswith(suffix)]
        cands = [b for b in cands if b and b[2] > b[0] and b[3] > b[1]]
        if cands:
            parts.append(frac(tag, max(cands, key=lambda b: (b[2]-b[0])*(b[3]-b[1]))))
    clicks = [bounds(n) for n in nodes if 'clickable="true"' in n]
    clicks = [b for b in clicks if b and b[2] > b[0] and b[3] > b[1]]
    if len(clicks) == 1:
        parts.append(frac("clk", clicks[0]))
for node in nodes:
    if 'focused="true"' in node:
        cls = re.search(r'class="([^"]*)"', node)
        if cls:
            parts.append("focused-" + cls.group(1).rsplit(".", 1)[-1].lower())
        break
if any('password="true"' in n for n in nodes):
    parts.append("pwdflag")
print(",".join(parts))
PYEOF
)
  if [[ -n "$layout" ]]; then found="${found:+$found,}$layout"; fi
  echo "PHOTOS_QA_SCREEN=${found:-none-known}"
}

# --- Sign in with the disposable test account -------------------------
# Generic sub-stage markers only, so a failure names the exact step
# (account list, email screen, password screen, consent) instead of
# stopping at sign-in-start with no diagnosis.
# Persistent-AVD hosts keep the Google session between jobs, so
# credential entry must be skipped when the expected account is
# already signed in: re-entering credentials on a live session is
# both pointless and a fresh challenge risk. The comparison happens
# in memory/temp only -- the account dump is never printed and the
# expected value is read from the environment by the helper, never
# placed on a command line. Secrets are still required to be present
# (checked at the top, fail-closed) even when this skips entry.
# A present-but-expired session is not detected here; it surfaces
# generically as a challenge/prompt failure later, without retry.
account_matches_expected() {
  a shell dumpsys account >"$tmp/accounts.txt" 2>/dev/null || return 1
  python3 - "$tmp/accounts.txt" <<'PYEOF'
import os, re, sys
expected = os.environ.get("PHOTOS_QA_EMAIL", "").strip().lower()
if not expected:
    sys.exit(1)
dump = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for name in re.findall(r"Account \{name=([^,]+), type=com\.google\}", dump):
    if name.strip().lower() == expected:
        sys.exit(0)
sys.exit(1)
PYEOF
  local status=$?
  rm -f "$tmp/accounts.txt"
  return "$status"
}

if account_matches_expected; then
  stage sign-in-already-signed-in
  stage sign-in-done
else
  stage sign-in-start
  a shell input keyevent 224 >/dev/null 2>&1 || true
  a shell wm dismiss-keyguard >/dev/null 2>&1 || true
  a shell am start -a android.settings.ADD_ACCOUNT_SETTINGS >/dev/null 2>&1 \
    || fail sign-in-intent
  # The intent may land on the accounts list (an "Add account" button)
  # or directly on the account-type list (a "Google" item).
  account_list=""
  for _ in $(seq 1 30); do
    check_challenge
    if ui_exact "google"; then account_list=1; break; fi
    if ui_exact "add account"; then
      tap_text "add account" || fail sign-in-add-account-tap
    fi
    sleep 2
  done
  [[ -n "$account_list" ]] || fail sign-in-account-list-timeout
  stage sign-in-account-list
  tap_text "google" || fail sign-in-google-tap
  # Wait for the email field itself, not one label wording. If the tap
  # did not leave the account list, re-tap Google a bounded number of
  # times; if an intermediate button-only screen appears, accept only
  # known benign entry labels. Challenge/rejected checks run every
  # iteration and stop the run immediately, as before.
  email_screen=""
  email_already_entered=""
  blind_email_typed=""
  webview_fallbacks=0
  retaps=0
  declare -A intermediate_tried=()
  # Run 50614752879: tapping Next advanced past the
  # google,sign-in,next screen to a surface fingerprinted only
  # "sign-in" (no field, button or known label) for the whole wait.
  # That is either a slow-rendering GMS sign-in surface or a form
  # whose field label/class we do not recognize yet, so recognize
  # the wider benign email-label variants below and wait longer
  # (bounded, well inside the 45-minute job timeout) before failing.
  for iter in $(seq 1 90); do
    check_challenge
    check_rejected
    if [[ -n "$blind_email_typed" ]]; then
      # The identifier was typed into the focused WebView field; only
      # a positively detected password screen advances from here, so
      # the email is never typed twice and the password is never
      # typed blind.
      if ui_contains "enter your password" \
          || ui_contains "forgot password" \
          || { ui_contains "welcome" && ui_contains "password"; }; then
        email_screen=1; email_already_entered=1; break
      fi
      # Run 50689913788: after the blind type, the real email screen
      # became exposed (edittext, forgot-email, create-account, next,
      # clickable-5, focused-webview) but this branch only waited for
      # a password screen, Enter had not submitted, and the
      # sole-clickable fallback could not fire with five clickables,
      # so it timed out on a usable email form. Recover from the
      # exposed form instead: if the field already holds an
      # email-shaped value, submit it with Next below; if it does
      # not, the blind type went nowhere and the normal field entry
      # below types it exactly once into the tapped field.
      if ui_has_edittext \
          && { ui_contains "forgot email" || ui_exact "next"; }; then
        if edittext_has_email; then
          stage sign-in-email-field-filled
          email_screen=1; email_already_entered=1
        else
          stage sign-in-email-field-empty
          email_screen=1; email_already_entered=""
        fi
        break
      fi
    elif ui_has_edittext || ui_contains "email or phone" \
        || ui_contains "forgot email" || ui_exact "email" \
        || ui_contains "enter your email" \
        || ui_contains "email address"; then
      email_screen=1; break
    fi
    # Sparse WebView sign-in surface (run 50674004956): staged,
    # bounded fallbacks, each at most once, challenge/rejected
    # checks above still run every iteration. Focus the WebView
    # field area first; if no field is exposed after that, type the
    # identifier into the focused field and submit with Enter; if
    # Enter did not submit, tap the only clickable node (the primary
    # action on a one-clickable surface) once.
    if ui_has_webview && ui_contains "sign in"; then
      if (( iter == 12 && webview_fallbacks == 0 )); then
        webview_fallbacks=1
        stage sign-in-webview-tap
        tap_webview_center || true
        sleep 2
        continue
      fi
      if (( iter == 25 && webview_fallbacks == 1 )); then
        webview_fallbacks=2
        stage sign-in-webview-email-type
        tap_webview_center || true
        sleep 1
        type_secret PHOTOS_QA_EMAIL || true
        blind_email_typed=1
        sleep 1
        a shell input keyevent 66 >/dev/null 2>&1 || true
        sleep 2
        continue
      fi
      if (( iter == 45 && webview_fallbacks == 2 )); then
        webview_fallbacks=3
        stage sign-in-webview-sole-clickable
        tap_sole_clickable || true
        sleep 2
        continue
      fi
    fi
    # Run 50590116107 timed out on a screen fingerprinted
    # google,sign-in,next with no email field: "sign in" there is the
    # screen title, not a button, so tapping it forever never advanced.
    # Prefer the actual Next button in that sign-in context, and tap
    # each intermediate label at most once so a non-button label cannot
    # starve the other entry paths or the Google re-tap below.
    intermediate=""
    for label in "use another account" "add another account" \
        "use a different account" "sign in with google" \
        "next" "sign in" "get started" "continue"; do
      if [[ -n "${intermediate_tried[$label]:-}" ]]; then continue; fi
      if ! ui_exact "$label"; then continue; fi
      if [[ "$label" == "next" ]] && ! ui_exact "google" \
          && ! ui_contains "sign in"; then
        continue
      fi
      intermediate="$label"; break
    done
    if [[ -n "$intermediate" ]]; then
      intermediate_tried["$intermediate"]=1
      tap_text "$intermediate" || true
    elif ui_exact "google" || ui_exact "add account"; then
      if (( retaps < 3 )); then
        retaps=$((retaps + 1))
        sleep 3
        if ui_exact "add account" && ! ui_exact "google"; then
          tap_text "add account" || true
          sleep 2
        fi
        tap_text "google" || true
      fi
    fi
    sleep 2
  done
  if [[ -z "$email_screen" ]]; then
    report_screen
    fail sign-in-email-screen-timeout
  fi
  stage sign-in-email-screen
  if [[ -z "$email_already_entered" ]]; then
    tap_edittext || tap_text "email or phone" || tap_text "email" \
      || fail sign-in-email-field-tap
    type_secret PHOTOS_QA_EMAIL || fail sign-in-email-type
    stage sign-in-email-entered
    hide_keyboard
    tap_text "next" || fail sign-in-email-next-tap
  else
    stage sign-in-email-entered
    # If we are still on the email form (forgot-email visible), the
    # identifier is in the field but Enter did not submit it, so tap
    # Next once. On a password screen there is no forgot-email label
    # and nothing is tapped here.
    dump_ui || true
    if ui_contains "forgot email"; then
      hide_keyboard
      tap_text "next" || tap_sole_clickable \
        || fail sign-in-email-next-tap
      stage sign-in-email-submitted
    fi
  fi
  password_screen=""
  for _ in $(seq 1 30); do
    check_challenge
    check_rejected
    # A bare EditText counts only with a password/welcome label and
    # once the email field is gone, so the password is never typed
    # back into an email field whose label wording merely differs.
    if ui_contains "enter your password" || ui_contains "forgot password" \
        || { ui_has_edittext \
             && { ui_contains "password" || ui_contains "welcome"; } \
             && ! ui_contains "email or phone" \
             && ! ui_contains "forgot email"; }; then
      password_screen=1; break
    fi
    sleep 2
  done
  if [[ -z "$password_screen" ]]; then
    report_screen
    fail sign-in-password-screen-timeout
  fi
  stage sign-in-password-screen
  tap_edittext || tap_text "enter your password" \
    || tap_text "enter password" || tap_text "password" \
    || fail sign-in-password-field-tap
  type_secret PHOTOS_QA_PASSWORD || fail sign-in-password-type
  stage sign-in-password-entered
  hide_keyboard
  tap_text "next" || fail sign-in-password-next-tap
  # Post-sign-in consent/setup screens vary; accept only known benign
  # prompts. Processing spinners mean a prompt may appear seconds
  # later, so require several consecutive prompt-free checks before
  # treating sign-in as settled.
  idle=0
  for _ in $(seq 1 60); do
    check_challenge
    check_rejected
    tapped=""
    for label in "i agree" "accept" "more" "don't copy" "don’t copy" \
        "not now" "skip"; do
      if ui_exact "$label"; then
        tap_text "$label" || fail sign-in-consent-tap
        tapped=1
        break
      fi
    done
    if [[ -n "$tapped" ]]; then idle=0; continue; fi
    idle=$((idle + 1))
    if (( idle >= 8 )); then break; fi
    sleep 2
  done
  # Confirm a Google account now exists on the device, generically:
  # the account dump is grepped in place and never printed.
  account_present=""
  for _ in $(seq 1 15); do
    if a shell dumpsys account 2>/dev/null | grep -q 'type=com.google'; then
      account_present=1; break
    fi
    sleep 2
  done
  [[ -n "$account_present" ]] || fail sign-in-not-confirmed
  stage sign-in-done
fi

# --- Synthetic video in the camera folder -----------------------------
# Unique name per run: on a persistent AVD a fixed name would resolve
# to the previous run's already-backed-up file, whose backup-finished
# hook will never fire again, and screenrecord may refuse to
# overwrite it. A fresh file gets a fresh media id and backup.
video_name="beatdrop-qa-$(date +%s)-$$.mp4"
a shell mkdir -p /sdcard/DCIM/Camera >/dev/null 2>&1 || fail video-dir
a shell screenrecord --time-limit 3 "/sdcard/DCIM/Camera/$video_name" \
  >/dev/null 2>&1 || fail video-record
a shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
  -d "file:///sdcard/DCIM/Camera/$video_name" >/dev/null 2>&1
sleep 3
media_id="$(a shell content query --uri content://media/external/video/media \
  --projection _id:_display_name 2>/dev/null | tr -d '\r' \
  | grep -F "$video_name" | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -n 1)"
[[ "$media_id" =~ ^[0-9]+$ ]] || fail video-media-id
expected_uri="content://media/external/video/media/$media_id"
stage video-created

# --- Open Photos, enable backup for the camera folder -----------------
a shell monkey -p com.google.android.apps.photos \
  -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || fail photos-launch
idle=0
for _ in $(seq 1 60); do
  check_challenge
  tapped=""
  for label in "turn on backup" "back up" "confirm" "allow" \
      "continue" "get started" "done"; do
    if ui_exact "$label"; then
      tap_text "$label" || fail photos-prompt-tap
      tapped=1
      break
    fi
  done
  if [[ -n "$tapped" ]]; then idle=0; continue; fi
  idle=$((idle + 1))
  if (( idle >= 8 )); then break; fi
  sleep 2
done
stage photos-opened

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
fail backup-hook-timeout
