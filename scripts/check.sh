#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 17 -Xlint:all -Werror -d "$out" app/src/main/java/com/alroy/beatdrop/Backlog.java tests/BacklogTest.java
java -cp "$out" com.alroy.beatdrop.BacklogTest
! grep -q 'android.permission.INTERNET' app/src/main/AndroidManifest.xml
