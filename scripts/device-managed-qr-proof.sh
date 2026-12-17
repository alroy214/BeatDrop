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
timeout 100 adb -s "$serial" shell am instrument -w \
  -e fixtureCert "$cert" -e fixtureKey "$(cat "$tmp/key.txt")" \
  com.alroy.beatdrop.managedqr.test/com.alroy.beatdrop.ManagedQrProof | tee "$tmp/report.txt"
grep -q '^MANAGED_QR_TLS_PROOF_OK' "$tmp/report.txt"
python3 - "$tmp/proof.sqlite" <<'PY'
import sqlite3, sys
with sqlite3.connect(sys.argv[1]) as db:
    assert db.execute("select link, revoked from videos").fetchall() == [(None, 1)]
    assert db.execute("select count(*) from qr_only").fetchone() == (1,)
    assert db.execute("select count(*) from recipients").fetchone() == (0,)
    assert db.execute("select count(*) from pushes").fetchone() == (0,)
print("MANAGED_QR_NO_CONTACTS_OR_PROVIDER_ACCESS")
PY
