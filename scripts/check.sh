#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 17 -Xlint:all -Werror -d "$out" \
  app/src/main/java/com/alroy/beatdrop/Backlog.java \
  app/src/main/java/com/alroy/beatdrop/VideoAttachment.java \
  app/src/main/java/com/alroy/beatdrop/VideoSelection.java \
  tests/BacklogTest.java tests/VideoAttachmentTest.java tests/VideoSelectionTest.java
java -cp "$out" com.alroy.beatdrop.BacklogTest
java -cp "$out" com.alroy.beatdrop.VideoAttachmentTest
java -cp "$out" com.alroy.beatdrop.VideoSelectionTest
! grep -q 'android.permission.INTERNET' app/src/main/AndroidManifest.xml
