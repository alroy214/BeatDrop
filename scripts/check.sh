#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 17 -Xlint:all -Werror -d "$out" \
  app/src/main/java/com/alroy/beatdrop/Backlog.java \
  app/src/main/java/com/alroy/beatdrop/VideoAttachment.java \
  app/src/main/java/com/alroy/beatdrop/VideoSelection.java \
  app/src/main/java/com/alroy/beatdrop/Recipients.java \
  app/src/main/java/com/alroy/beatdrop/VideoDeliveryLink.java \
  app/src/main/java/com/alroy/beatdrop/PhotosLink.java \
  app/src/main/java/com/alroy/beatdrop/WhatsAppRecipient.java \
  app/src/main/java/com/alroy/beatdrop/EventSession.java \
  app/src/main/java/com/alroy/beatdrop/DriveVideoUpload.java \
  app/src/main/java/com/alroy/beatdrop/Delivery.java \
  app/src/main/java/com/alroy/beatdrop/ShareMessage.java \
  app/src/main/java/com/alroy/beatdrop/AccentColor.java \
  app/src/main/java/com/alroy/beatdrop/PhotosHandoff.java \
  app/src/main/java/com/alroy/beatdrop/QrIdentity.java \
  app/src/main/java/com/alroy/beatdrop/ProviderActionPolicy.java \
  app/src/main/java/com/alroy/beatdrop/CameraEventPolicy.java \
  app/src/main/java/com/alroy/beatdrop/DriveLinkReview.java \
  app/src/main/java/com/alroy/beatdrop/DriveShareConsent.java \
  tests/DriveShareConsentTest.java tests/DriveLinkReviewTest.java tests/DriveVideoUploadTest.java tests/CameraEventPolicyTest.java tests/ShareMessageTest.java tests/QrIdentityTest.java tests/ProviderActionPolicyTest.java tests/PhotosHandoffTest.java tests/AccentColorTest.java tests/DeliveryTest.java tests/EventSessionTest.java tests/WhatsAppRecipientTest.java tests/PhotosLinkTest.java tests/BacklogTest.java tests/VideoAttachmentTest.java tests/VideoSelectionTest.java tests/RecipientsTest.java
java -cp "$out" com.alroy.beatdrop.BacklogTest
java -cp "$out" com.alroy.beatdrop.VideoAttachmentTest
java -cp "$out" com.alroy.beatdrop.VideoSelectionTest
java -cp "$out" com.alroy.beatdrop.RecipientsTest
java -cp "$out" com.alroy.beatdrop.PhotosLinkTest
java -cp "$out" com.alroy.beatdrop.WhatsAppRecipientTest
java -cp "$out" com.alroy.beatdrop.EventSessionTest
java -cp "$out" com.alroy.beatdrop.DriveShareConsentTest
java -cp "$out" com.alroy.beatdrop.DriveLinkReviewTest
java -cp "$out" com.alroy.beatdrop.DriveVideoUploadTest
java -cp "$out" com.alroy.beatdrop.DeliveryTest
java -cp "$out" com.alroy.beatdrop.ShareMessageTest
java -cp "$out" com.alroy.beatdrop.AccentColorTest
java -cp "$out" com.alroy.beatdrop.PhotosHandoffTest
java -cp "$out" com.alroy.beatdrop.ProviderActionPolicyTest
java -cp "$out" com.alroy.beatdrop.QrIdentityTest
java -cp "$out" com.alroy.beatdrop.CameraEventPolicyTest
grep -q 'android:usesCleartextTraffic="false"' app/src/main/AndroidManifest.xml
if grep -Fxq 'com.google.android.apps.photos' app/src/main/resources/META-INF/xposed/scope.list; then
  echo "Google Photos must not be in the Xposed package scope" >&2
  exit 1
fi
(cd resolver && python3 -m unittest -v)
