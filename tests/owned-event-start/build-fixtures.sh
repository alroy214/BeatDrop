#!/usr/bin/env bash
set -euo pipefail
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
out="${1:?Output directory required}"
tools="${ANDROID_HOME:?}/build-tools/35.0.0"
platform="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p "$out"
out="$(cd "$out" && pwd)"
# Disposable CI-only identity, never used by a project or distributed.
keytool -genkeypair -keystore "$out/fixture.jks" -storepass fixture-only -keypass fixture-only \
    -alias fixture -keyalg RSA -keysize 2048 -validity 2 -dname "CN=Synthetic Android fixture"
for app in publisher caller; do
    dir="$out/$app"
    mkdir -p "$dir/classes" "$dir/dex"
    javac --release 17 -classpath "$platform" -d "$dir/classes" "$src/$app/"*.java
    jar --create --file "$dir/fixture.jar" -C "$dir/classes" .
    "$tools/d8" --lib "$platform" --min-api 33 --output "$dir/dex" "$dir/fixture.jar"
    "$tools/aapt2" link -I "$platform" --manifest "$src/$app/AndroidManifest.xml" -o "$dir/raw.apk"
    (cd "$dir/dex" && zip -q -j "$dir/raw.apk" classes.dex)
    "$tools/zipalign" -f 4 "$dir/raw.apk" "$dir/aligned.apk"
    "$tools/apksigner" sign --ks "$out/fixture.jks" --ks-pass pass:fixture-only \
        --key-pass pass:fixture-only --out "$out/$app.apk" "$dir/aligned.apk"
    "$tools/apksigner" verify "$out/$app.apk"
    test "$("$tools/aapt2" dump packagename "$out/$app.apk")" = "com.alroy.eventproof.$app"
done
