#!/usr/bin/env bash
set -euo pipefail
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
[[ "$sdk" = 37 ]]
list=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')
[[ "$list" =~ ^[a-z0-9_,.-]+$ ]]
case ",$list," in
  *,arm64-v8a,*) echo 'camera_go_arm64_supported=true' ;;
  *) echo 'camera_go_arm64_supported=false' ;;
esac
printf 'emulator_reported_abis=%s\n' "$list"
paths=$(adb shell pm path com.google.android.apps.cameralite | tr -d '\r' || true)
case "$paths" in
  package:*) echo 'camera_go_preinstalled=true' ;;
  *) echo 'camera_go_preinstalled=false' ;;
esac
