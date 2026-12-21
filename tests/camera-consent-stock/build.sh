#!/usr/bin/env bash
set -euo pipefail
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
out="${1:?Output directory required}"
sdk="${ANDROID_HOME:?}/platforms/android-35/android.jar"
tools="$ANDROID_HOME/build-tools/35.0.0"
mkdir -p "$out/classes" "$out/dex"
out="$(cd "$out" && pwd)"
javac --release 17 -classpath "$sdk" -d "$out/classes" "$src/Caller.java"
jar --create --file "$out/caller.jar" -C "$out/classes" .
"$tools/d8" --lib "$sdk" --min-api 33 --output "$out/dex" "$out/caller.jar"
"$tools/aapt2" link -I "$sdk" --manifest "$src/AndroidManifest.xml" -o "$out/raw.apk"
(cd "$out/dex" && zip -q -j "$out/raw.apk" classes.dex)
"$tools/zipalign" -f 4 "$out/raw.apk" "$out/aligned.apk"
keytool -genkeypair -keystore "$out/sender-test.jks" -storepass camera-fixture-only -keypass camera-fixture-only \
    -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname "CN=BeatDrop owned synthetic camera caller"
"$tools/apksigner" sign --ks "$out/sender-test.jks" --ks-pass pass:camera-fixture-only \
    --key-pass pass:camera-fixture-only --out "$out/caller.apk" "$out/aligned.apk"
"$tools/apksigner" verify "$out/caller.apk"
