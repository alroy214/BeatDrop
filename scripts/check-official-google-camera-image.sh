#!/usr/bin/env bash
set -euo pipefail
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 37 ]]
package=com.google.android.GoogleCamera
paths=$(adb shell pm path "$package" 2>/dev/null | tr -d '\r' || true)
if [[ "$paths" != package:* ]]; then
  echo "official_google_camera_present=false"
  exit 0
fi
echo "official_google_camera_present=true"
activity=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$package" 2>/dev/null | tr -d '\r' || true)
if [[ "$activity" == *"$package/"* ]]; then
  echo "official_google_camera_launchable=true"
else
  echo "official_google_camera_launchable=false"
fi
