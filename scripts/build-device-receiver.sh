#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tools="${ANDROID_HOME:?}/build-tools/35.0.0"
android_jar="$ANDROID_HOME/platforms/android-35/android.jar"
source_dir="$root/tests/device-receiver"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cd "$work"
javac -source 8 -target 8 -classpath "$android_jar" -d . "$source_dir/SmokeReceiver.java"
"$tools/d8" --lib "$android_jar" --min-api 33 --output . com/alroy/beatdrop/testreceiver/SmokeReceiver.class
"$tools/aapt2" link -I "$android_jar" --manifest "$source_dir/AndroidManifest.xml" -o unsigned.apk
zip -q -0 unsigned.apk classes.dex
"$tools/zipalign" -f 4 unsigned.apk aligned.apk
keytool -genkeypair -keystore fixture.jks -storepass fixturepass -keypass fixturepass \
  -alias fixture -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=BeatDrop CI Receiver' >/dev/null 2>&1
"$tools/apksigner" sign --ks fixture.jks --ks-pass pass:fixturepass --out "$1" aligned.apk
