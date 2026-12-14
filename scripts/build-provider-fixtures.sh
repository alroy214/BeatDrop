#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
[[ "$1" == /* ]]
out="$1"
mkdir -p "$out"
tools="${ANDROID_HOME:?}/build-tools/35.0.0"
android_jar="$ANDROID_HOME/platforms/android-35/android.jar"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
keytool -genkeypair -keystore "$work/fixture.jks" -storepass fixturepass -keypass fixturepass \
  -alias fixture -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=BeatDrop Offline CI Fixtures' >/dev/null 2>&1
mkdir -p "$work/classes" "$work/dex" "$work/res/values"
javac -source 8 -target 8 -classpath "$android_jar" -d "$work/classes" "$root/tests/provider-fixtures/ProviderFixture.java"
"$tools/d8" --lib "$android_jar" --min-api 26 --output "$work/dex" $(find "$work/classes" -name '*.class')
echo '<resources><item type="id" name="conversation_contact_name"/></resources>' > "$work/res/values/ids.xml"
"$tools/aapt2" compile --dir "$work/res" -o "$work/res.zip"
for pkg in com.alroy.beatdrop.fixture.photos com.alroy.beatdrop.fixture.whatsapp; do
  if [[ "$pkg" == com.alroy.beatdrop.fixture.photos ]]; then data='<data android:scheme="content" android:mimeType="video/*"/>'; else data='<data android:scheme="https" android:host="wa.me"/>'; fi
  sed "s|__PACKAGE__|$pkg|g;s|__DATA__|$data|g" "$root/tests/provider-fixtures/AndroidManifest.xml.in" > "$work/AndroidManifest.xml"
  "$tools/aapt2" link -I "$android_jar" --manifest "$work/AndroidManifest.xml" "$work/res.zip" -o "$work/unsigned.apk"
  (cd "$work/dex" && zip -q -0 "$work/unsigned.apk" classes.dex)
  "$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
  "$tools/apksigner" sign --ks "$work/fixture.jks" --ks-pass pass:fixturepass --out "$out/$pkg.apk" "$work/aligned.apk"
  "$tools/apksigner" verify "$out/$pkg.apk"
  if "$tools/aapt" dump permissions "$out/$pkg.apk" | grep -q android.permission.INTERNET; then exit 1; fi
done
