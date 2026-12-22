#!/usr/bin/env bash
# Issue #93 persistent-AVD launcher for self-hosted hosts
# (GitHub Codespaces / Freestyle VM). The AVD and its userdata live on
# the host filesystem, outside the runner workdir, so the Google
# session and device identity survive between jobs. This script never
# creates, wipes or deletes an AVD: host setup provisions it once
# (API 37 google_apis_ps16k, pixel_9_pro, name $PHOTOS_QA_AVD) and a
# missing AVD is a generic failure, not something to recreate here --
# recreating it would silently destroy the persistence this lane
# exists for. Secrets arrive as env vars and are inherited by the
# proof script; they are never echoed, traced or put on a command
# line. No artifacts: emulator output goes to a temp file that is
# deleted, and only generic stage/failure markers are printed.
set -uo pipefail
set +x

fail() { echo "PHOTOS_QA_FAIL=${1:-unspecified}"; echo "PHOTOS_QA_RESULT=fail"; exit 1; }
stage() { echo "PHOTOS_QA_STAGE=$1"; }

avd_name="${PHOTOS_QA_AVD:-beatdrop-qa}"
sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$sdk_root" ]] || fail sdk-missing
emulator_bin="$sdk_root/emulator/emulator"
adb_bin="$sdk_root/platform-tools/adb"
[[ -x "$emulator_bin" ]] || fail emulator-missing
[[ -x "$adb_bin" ]] || fail adb-missing
# The proof and Xposed scripts call bare `adb`; make the host SDK's
# platform-tools win over anything else on PATH.
export PATH="$sdk_root/platform-tools:$sdk_root/emulator:$PATH"
export ANDROID_HOME="$sdk_root"

# ANDROID_AVD_HOME is honoured when host setup sets it; otherwise the
# emulator default (~/.android/avd) applies. Either way the AVD must
# already exist under the runner user's account.
avd_exists() {
  "$emulator_bin" -list-avds 2>/dev/null | tr -d '\r' \
    | grep -Fxq "$avd_name"
}

# Android lint crashes on newer JDKs (observed on the Codespaces host:
# lintVitalAnalyzeRelease died with the JDK version string as its only
# message). The build needs JDK 17 exactly, like the GitHub-hosted
# lane's setup-java. Provision Temurin 17 into a host cache once and
# export it for later steps via GITHUB_ENV; never print paths with
# account data beyond the generic stage marker.
ensure_jdk17() {
  local major=""
  if command -v java >/dev/null 2>&1; then
    major="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1)"
  fi
  [[ "$major" == "17" ]] && return 0
  local cache="$HOME/.cache/beatdrop-jdk17"
  if [[ ! -x "$cache/bin/java" ]]; then
    local tmpdl
    tmpdl="$(mktemp -d)" || fail jdk17-provision
    curl -fsSL -o "$tmpdl/jdk.tar.gz" \
      "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse" \
      || fail jdk17-provision
    mkdir -p "$cache"
    tar -xzf "$tmpdl/jdk.tar.gz" -C "$cache" --strip-components=1 \
      || fail jdk17-provision
    rm -rf "$tmpdl"
  fi
  [[ -x "$cache/bin/java" ]] || fail jdk17-provision
  export JAVA_HOME="$cache"
  export PATH="$cache/bin:$PATH"
  if [[ -n "${GITHUB_ENV:-}" ]]; then
    {
      echo "JAVA_HOME=$cache"
      echo "PATH=$cache/bin:$PATH"
    } >> "$GITHUB_ENV"
  fi
  stage host-jdk17-ready
}

# Codespaces disk is tight (32 GB, ~10 GB free): the default 12 GB
# userdata partition does not fit. Before first boot only (no userdata
# image yet, so nothing persistent is touched), shrink the data
# partition to 6 GB -- ample for Photos + one test video.
shrink_avd_disk_if_fresh() {
  local avd_dir="${ANDROID_AVD_HOME:-$HOME/.android/avd}/$avd_name.avd"
  local config="$avd_dir/config.ini"
  [[ -f "$config" ]] || return 0
  [[ -e "$avd_dir/userdata-qemu.img" ]] && return 0
  if grep -q '^disk.dataPartition.size' "$config"; then
    sed -i 's/^disk.dataPartition.size.*/disk.dataPartition.size=6G/' "$config"
  else
    echo 'disk.dataPartition.size=6G' >> "$config"
  fi
  stage avd-disk-6g
}

# Headless emulator still links X11/xcb libs (observed FATAL:
# Could not open libX11-xcb.so.1 on Codespaces). Install the small
# set once via apt when missing; no-op afterwards.
ensure_emulator_libs() {
  if ldconfig -p 2>/dev/null | grep -q 'libX11-xcb.so.1'; then
    return 0
  fi
  command -v apt-get >/dev/null 2>&1 || fail emulator-libs-missing
  sudo apt-get update -qq >/dev/null 2>&1 || fail emulator-libs-install
  sudo apt-get install -y -qq libx11-xcb1 libxcb1 libxkbcommon0 \
    libgl1 libegl1 libpulse0 libnss3 >/dev/null 2>&1 \
    || fail emulator-libs-install
  stage host-emulator-libs-ready
}

preflight() {
  ensure_jdk17
  ensure_emulator_libs
  shrink_avd_disk_if_fresh
  command -v java >/dev/null 2>&1 || fail java-missing
  command -v gradle >/dev/null 2>&1 || fail gradle-missing
  # Without KVM the emulator is unusably slow for this proof; fail
  # fast with a generic code instead of timing out mid-sign-in.
  [[ -r /dev/kvm && -w /dev/kvm ]] || fail kvm-unavailable
  avd_exists || fail avd-missing
  stage persistent-host-ready
}

if [[ "${1:-}" == "--preflight" ]]; then
  preflight
  exit 0
fi

preflight

tmp="$(mktemp -d)"
emulator_pid=""
started_emulator=""
cleanup() {
  # Kill only an emulator this script started, cleanly via adb so
  # userdata is flushed to the persistent AVD; never -wipe-data,
  # never delete the AVD. A pre-existing emulator is left running.
  if [[ -n "$started_emulator" && -n "$emulator_pid" ]] \
      && kill -0 "$emulator_pid" 2>/dev/null; then
    timeout 30 "$adb_bin" emu kill >/dev/null 2>&1 || true
    for _ in $(seq 1 30); do
      kill -0 "$emulator_pid" 2>/dev/null || break
      sleep 2
    done
    if kill -0 "$emulator_pid" 2>/dev/null; then
      kill "$emulator_pid" >/dev/null 2>&1 || true
    fi
    wait "$emulator_pid" 2>/dev/null || true
  fi
  rm -rf "$tmp"
  unset PHOTOS_QA_EMAIL PHOTOS_QA_PASSWORD
}
trap cleanup EXIT

"$adb_bin" start-server >/dev/null 2>&1 || fail adb-server
mapfile -t devices < <("$adb_bin" devices 2>/dev/null \
  | awk 'NR>1 && $2=="device" {print $1}')
if (( ${#devices[@]} > 1 )); then fail multiple-devices; fi
if (( ${#devices[@]} == 1 )); then
  [[ "${devices[0]}" == emulator-* ]] || fail device-not-emulator
  # Reuse the already-running persistent emulator; cleanup leaves it
  # running because this script did not start it.
  stage persistent-emulator-reused
else
  stage persistent-emulator-start
  # -no-snapshot: cold-boot from the on-disk userdata every run and
  # write state back to it on exit, instead of resuming/saving a RAM
  # snapshot that can go stale or lock. No -wipe-data, ever.
  "$emulator_bin" -avd "$avd_name" \
    -no-window -no-audio -no-boot-anim \
    -gpu swiftshader_indirect -no-snapshot \
    >"$tmp/emulator.log" 2>&1 &
  emulator_pid=$!
  started_emulator=1
fi

# Bounded boot wait; the proof script re-checks boot itself, this
# only avoids handing it a half-booted device.
serial=""
deadline=$((SECONDS + 120))
while (( SECONDS < deadline )); do
  mapfile -t devices < <("$adb_bin" devices 2>/dev/null \
    | awk 'NR>1 && $2=="device" {print $1}')
  if (( ${#devices[@]} == 1 )); then serial="${devices[0]}"; break; fi
  if (( ${#devices[@]} > 1 )); then fail multiple-devices; fi
  if [[ -n "$started_emulator" ]] \
      && ! kill -0 "$emulator_pid" 2>/dev/null; then
    # Generic diagnostic only: emulator ERROR/FATAL lines with host
    # paths stripped; no account or session data is in this log.
    grep -iE "error|fatal|cannot|failed" "$tmp/emulator.log" 2>/dev/null \
      | sed -E "s#(/home|/Users)/[^ /]+#HOME#g" | head -n 10 \
      | while IFS= read -r line; do echo "PHOTOS_QA_EMULATOR_ERROR=$line"; done
    fail emulator-exited
  fi
  sleep 2
done
[[ "$serial" == emulator-* ]] || fail device-not-found
deadline=$((SECONDS + 600))
booted=""
while (( SECONDS < deadline )); do
  if [[ "$("$adb_bin" -s "$serial" shell getprop sys.boot_completed \
        2>/dev/null | tr -d '\r')" == 1 ]]; then
    booted=1; break
  fi
  if [[ -n "$started_emulator" ]] \
      && ! kill -0 "$emulator_pid" 2>/dev/null; then
    fail emulator-exited
  fi
  sleep 2
done
[[ -n "$booted" ]] || fail boot-timeout
stage persistent-emulator-ready

# Match the GitHub-hosted lane's disable-animations behaviour.
for setting in window_animation_scale transition_animation_scale \
    animator_duration_scale; do
  "$adb_bin" -s "$serial" shell settings put global "$setting" 0 \
    >/dev/null 2>&1 || true
done

PACKAGE="${PACKAGE:-com.alroy.beatdrop}" \
  bash scripts/photos-qa-signed-in.sh
status=$?
# cleanup (trap) stops the emulator we started, keeping userdata.
exit "$status"
