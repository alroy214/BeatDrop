#!/usr/bin/env bash
# Inert preflight: invoke only from the reviewed stock GitHub Actions emulator job.
set +x
set -euo pipefail
umask 077
fail() { printf 'Camera Go install preflight: %s\n' "$1" >&2; exit 1; }

[[ ${GITHUB_ACTIONS:-} == true && ${GITHUB_REPOSITORY:-} == alroy214/BeatDrop ]] ||
  fail 'not running in the authorized repository runner'
[[ -n ${RUNNER_TEMP:-} && -d $RUNNER_TEMP ]] || fail 'runner temp directory unavailable'
[[ -n ${BEATDROP_CAMERA_GO_FIXTURE:-} && -f $BEATDROP_CAMERA_GO_FIXTURE &&
   ! -L $BEATDROP_CAMERA_GO_FIXTURE ]] ||
  fail 'approved private input absent; no download attempted'
fixture=$(realpath -e -- "$BEATDROP_CAMERA_GO_FIXTURE" 2>/dev/null) || fail 'invalid private input'
temp=$(realpath -e -- "$RUNNER_TEMP" 2>/dev/null) || fail 'runner temp directory unavailable'
[[ $fixture == "$temp/"* ]] || fail 'input is not staged in the private runner temp directory'

serial=${BEATDROP_CAMERA_GO_EMULATOR_SERIAL:-}
[[ $serial =~ ^emulator-[0-9]+$ ]] || fail 'an explicit emulator serial is required'
[[ -n ${ANDROID_HOME:-} ]] || fail 'Android SDK unavailable'
tools="$ANDROID_HOME/build-tools/37.0.0"
[[ -x "$tools/apksigner" && -x "$tools/aapt" && -x "$ANDROID_HOME/platform-tools/adb" ]] ||
  fail 'pinned Android build-tools or platform-tools unavailable'
adb=( "$ANDROID_HOME/platform-tools/adb" -s "$serial" )
device() { "${adb[@]}" "$@" 2>/dev/null; }
value() { device shell getprop "$1" | tr -d '\r\n'; }
[[ $(device get-state) == device && $(value ro.kernel.qemu) == 1 &&
   $(value sys.boot_completed) == 1 && $(value ro.build.version.sdk) == 37 &&
   $(value ro.product.cpu.abilist) =~ (^|,)arm64-v8a(,|$) &&
   $(device shell id -u | tr -d '\r\n') == 2000 ]] ||
  fail 'booted stock API 37 emulator with ARM64 support not verified'

package=com.google.android.apps.cameralite
digest=d0f2a1f0e412c4866f6dafc42b862568eb826defeca7cecc3833dce708c1a3d0
cert=d101bcb3ffcc37aba66e3809aa19df8ffe7f1401d289e2628c14e1f618e69876
verify_apk() {
  local input=$1 hash sign fingerprint badging
  hash=$(sha256sum < "$input") || return 1
  [[ ${hash%% *} == "$digest" ]] || return 1
  sign=$("$tools/apksigner" verify --verbose --print-certs \
    --min-sdk-version 37 --max-sdk-version 37 "$input" 2>/dev/null) || return 1
  grep -Fqx 'Number of signers: 1' <<< "$sign" || return 1
  grep -Fqx 'Verified for SourceStamp: true' <<< "$sign" || return 1
  fingerprint=$(sed -nE 's/^V3\.1 Signer: \(minSdkVersion=33, maxSdkVersion=[0-9]+\) certificate SHA-256 digest: ([0-9a-f]{64})$/\1/p' <<< "$sign") || return 1
  [[ $fingerprint == "$cert" ]] || return 1
  badging=$("$tools/aapt" dump badging "$input" 2>/dev/null) || return 1
  grep -Fq -- "package: name='$package' versionCode='35448' versionName='3.8.482694574_release' " <<< "$badging" ||
    return 1
  grep -Fxq "native-code: 'arm64-v8a'" <<< "$badging"
}
verify_apk "$fixture" || fail 'private input does not match the approved package, bytes and API 37 signer'

present=$(device shell pm list packages --user 0 "$package" | tr -d '\r') ||
  fail 'cannot read installed package inventory'
case "$present" in
  '')
    result=$(device install "$fixture" | tr -d '\r') || fail 'Android rejected the normal package installation'
    [[ $result == Success ]] || fail 'Android did not report installation success'
    ;;
  "package:$package") ;; # Never replace, downgrade, uninstall or alter an existing package.
  *) fail 'unexpected package inventory result' ;;
esac
location=$(device shell pm path --user 0 "$package" | tr -d '\r') || fail 'installed app location unavailable'
[[ $location =~ ^package:/data/app/[-._~+/=[:alnum:]]+/base\.apk$ ]] || fail 'expected one regular installed base APK'
proof=$(mktemp -d "$temp/beatdrop-camera-go-proof.XXXXXXXX") || fail 'could not allocate runner-only verification folder'
trap 'rm -f -- "$proof/base.apk"; rmdir -- "$proof"' EXIT
device pull "${location#package:}" "$proof/base.apk" >/dev/null || fail 'could not read back installed app'
verify_apk "$proof/base.apk" || fail 'installed package does not match the exact approved original'
printf '%s\n' 'CAMERA_GO_INSTALL_VERIFIED package=com.google.android.apps.cameralite versionCode=35448' \
  'BEATDROP_CAMERA_GO_BUTTON_NOT_TESTED'
