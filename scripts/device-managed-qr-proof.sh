#!/usr/bin/env bash
set -euo pipefail
# A disposable Android emulator only. No physical hardware, provider login, or remote resolver.
serial="${ANDROID_SERIAL:-}"
[[ "$serial" == emulator-* ]]
a() { adb -s "$serial" "$@"; }
[[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(a shell getprop ro.build.type | tr -d '\r')" == userdebug ]]
tmp="$(mktemp -d)"
fixture=""
cleanup() {
  a reverse --remove tcp:443 >/dev/null 2>&1 || true
  a uninstall com.alroy.beatdrop.managedqr.test >/dev/null 2>&1 || true
  a uninstall com.alroy.beatdrop.managedqr >/dev/null 2>&1 || true
  if [[ -n "$fixture" ]]; then kill "$fixture" >/dev/null 2>&1 || true; fi
  rm -rf "$tmp"
}
trap cleanup EXIT
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=localhost \
  -addext 'subjectAltName=DNS:localhost' -keyout "$tmp/key.pem" -out "$tmp/cert.pem" 2>/dev/null
python3 scripts/managed-qr-proof-server.py "$tmp" &
fixture=$!
for _ in $(seq 1 80); do
  [[ ! -s "$tmp/port.txt" ]] || break
  sleep .1
done
[[ -s "$tmp/port.txt" ]]
port="$(cat "$tmp/port.txt")"
# Android's reverse daemon may require userdebug root to bind the conventional HTTPS port.
if ! a reverse tcp:443 "tcp:$port"; then
  a root
  timeout 30 adb -s "$serial" wait-for-device
  a reverse tcp:443 "tcp:$port"
fi
a install -t app/build/outputs/apk/debug/app-debug.apk
a install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
cert="$(openssl x509 -in "$tmp/cert.pem" -outform DER | base64 -w0)"
phase() {
  timeout 100 adb -s "$serial" shell am instrument -w \
    -e fixtureCert "$cert" -e fixtureKey "$(cat "$tmp/key.txt")" -e fixturePhase "$1" \
    com.alroy.beatdrop.managedqr.test/com.alroy.beatdrop.ManagedQrProof | tee "$tmp/$1.txt"
  grep -q "^$2" "$tmp/$1.txt"
}
restart_app() {
  a shell am force-stop com.alroy.beatdrop.managedqr
  [[ -z "$(a shell pidof com.alroy.beatdrop.managedqr | tr -d '\r')" ]]
}
phase reserve_publish MANAGED_QR_RESTART_PUBLISH_PENDING
restart_app
phase resume_publish MANAGED_QR_RESTART_REVOKE_PENDING
restart_app
phase resume_revoke MANAGED_QR_TLS_PROOF_OK
python3 - "$tmp/proof.sqlite" <<'PY'
import sqlite3, sys
# Counts only in diagnostics: never print tokens, links, or keys.
# New QRs are registration-mode (per-QR public key, encrypted recipient
# registrations), not legacy qr_only; revoke deletes registrations.
with sqlite3.connect(sys.argv[1]) as db:
    counts = {table: db.execute(f"select count(*) from {table}").fetchone()[0]
              for table in ("qr_only", "registration_qr", "registrations",
                            "recipients", "pushes")}
    videos = db.execute("select link is null, revoked from videos").fetchall()
    print(f"MANAGED_QR_DB_COUNTS {counts} videos_link_null_revoked={videos}")
    assert videos == [(1, 1)], videos
    assert counts == {"qr_only": 0, "registration_qr": 1, "registrations": 0,
                      "recipients": 0, "pushes": 0}, counts
print("MANAGED_QR_NO_CONTACTS_OR_PROVIDER_ACCESS")
PY

# Reuse the Gradle-built instrumentation APK and its matched disposable test signer.
restart_app
clip=$(tr -d '\n\r' < tests/fixtures/synthetic-local-share.mp4.b64)
timeout 90 adb -s "$serial" shell am instrument -w \
  -e fixture "$clip" -e fixturePhase drive_recreate \
  com.alroy.beatdrop.managedqr.test/com.alroy.beatdrop.ManagedQrProof | tee "$tmp/drive-recreate.txt"
grep -Fxq BEATDROP_MANAGED_DRIVE_PROOF_PASS "$$tmp/drive-recreate.txt"
mkdir -p home-screenshots
adb pull /sdcard/Android/data/com.alroy.beatdrop.managedqr/files/drive-dialog.png home-screenshots/drive-dialog.png
test -s home-screenshots/drive-dialog.png "$tmp/drive-recreate.txt"
