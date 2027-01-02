#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 17 -Xlint:all -Werror -d "$out" \
  app/src/productAccount/java/com/alroy/beatdrop/ProductAccountIdentityProof.java \
  tests/ProductAccountIdentityProofTest.java \
  app/src/main/java/com/alroy/beatdrop/Backlog.java \
  app/src/main/java/com/alroy/beatdrop/VideoAttachment.java \
  app/src/main/java/com/alroy/beatdrop/VideoSelection.java \
  app/src/main/java/com/alroy/beatdrop/Recipients.java \
  app/src/main/java/com/alroy/beatdrop/PhotosLink.java \
  app/src/main/java/com/alroy/beatdrop/WhatsAppRecipient.java \
  app/src/main/java/com/alroy/beatdrop/EventStartTicket.java \
  app/src/main/java/com/alroy/beatdrop/EventSession.java \
  app/src/main/java/com/alroy/beatdrop/EventMode.java \
  app/src/main/java/com/alroy/beatdrop/DeliveryJson.java \
  app/src/main/java/com/alroy/beatdrop/DeliveryQueueCodec.java \
  app/src/main/java/com/alroy/beatdrop/DeliveryChannel.java \
  app/src/main/java/com/alroy/beatdrop/DeliveryRequest.java \
  app/src/main/java/com/alroy/beatdrop/DeliveryLink.java \
  app/src/main/java/com/alroy/beatdrop/DeliveryHandoff.java \
  app/src/managedQr/java/com/alroy/beatdrop/DriveLinkAttempt.java \
  app/src/managedQr/java/com/alroy/beatdrop/DriveVideoUpload.java \
  app/src/managedQr/java/com/alroy/beatdrop/DriveShareConsent.java \
  app/src/managedQr/java/com/alroy/beatdrop/DriveLinkReview.java \
  app/src/managedQr/java/com/alroy/beatdrop/DriveQueueTransfer.java \
  app/src/main/java/com/alroy/beatdrop/ManagedDriveHandoff.java \
  app/src/main/java/com/alroy/beatdrop/ManagedQr.java \
  app/src/main/java/com/alroy/beatdrop/QrRegistrationCrypto.java \
  app/src/main/java/com/alroy/beatdrop/QrDelivery.java \
  app/src/main/java/com/alroy/beatdrop/AccentColor.java \
  app/src/main/java/com/alroy/beatdrop/PhotosHandoff.java \
  app/src/main/java/com/alroy/beatdrop/QrIdentity.java \
  app/src/main/java/com/alroy/beatdrop/ProviderActionPolicy.java \
  app/src/main/java/com/alroy/beatdrop/PhotosSettingsAnchor.java \
  app/src/main/java/com/alroy/beatdrop/CameraEventPolicy.java \
  app/src/main/java/com/alroy/beatdrop/CapabilityTier.java \
  app/src/main/java/com/alroy/beatdrop/PreviewUpdateContract.java \
  app/src/main/java/com/alroy/beatdrop/OwnerWhatsApp.java \
  app/src/main/java/com/alroy/beatdrop/PhotosBackupEvent.java \
  app/src/main/java/com/alroy/beatdrop/PhotosBackupResolver.java \
  app/src/main/java/com/alroy/beatdrop/PhotosLinkCapture.java \
  app/src/main/java/com/alroy/beatdrop/PhotosLinkResolver.java \
  app/src/main/java/com/alroy/beatdrop/PhotosLinkAssociation.java \
  app/src/main/java/com/alroy/beatdrop/xposed/PhotosDexScanner.java \
  tests/CameraEventPolicyTest.java tests/CapabilityTierTest.java tests/PhotosSettingsAnchorTest.java tests/QrIdentityTest.java tests/ProviderActionPolicyTest.java tests/PhotosHandoffTest.java tests/AccentColorTest.java tests/DeliveryQueueCodecTest.java tests/EventSessionTest.java tests/EventModeTest.java tests/EventStartTicketTest.java tests/WhatsAppRecipientTest.java tests/PhotosLinkTest.java tests/BacklogTest.java tests/VideoAttachmentTest.java tests/VideoSelectionTest.java tests/RecipientsTest.java tests/DeliveryChannelTest.java tests/DeliveryLinkTest.java tests/DeliveryHandoffTest.java tests/QrDeliveryTest.java tests/ManagedQrTest.java tests/QrRegistrationTest.java tests/ManagedDriveHandoffTest.java tests/DriveLinkAttemptTest.java tests/PreviewUpdateContractTest.java tests/OwnerWhatsAppTest.java tests/PhotosBackupHookTest.java tests/PhotosLinkSliceTest.java tests/DriveQueueTransferTest.java
java -cp "$out" com.alroy.beatdrop.ProductAccountIdentityProofTest
java -cp "$out" com.alroy.beatdrop.BacklogTest
java -cp "$out" com.alroy.beatdrop.VideoAttachmentTest
java -cp "$out" com.alroy.beatdrop.VideoSelectionTest
java -cp "$out" com.alroy.beatdrop.RecipientsTest
java -cp "$out" com.alroy.beatdrop.PhotosLinkTest
java -cp "$out" com.alroy.beatdrop.WhatsAppRecipientTest
java -cp "$out" com.alroy.beatdrop.EventSessionTest
java -cp "$out" com.alroy.beatdrop.EventModeTest
java -cp "$out" com.alroy.beatdrop.EventStartTicketTest
java -cp "$out" com.alroy.beatdrop.DeliveryQueueCodecTest
java -cp "$out" com.alroy.beatdrop.DeliveryChannelTest
java -cp "$out" com.alroy.beatdrop.DeliveryLinkTest
java -cp "$out" com.alroy.beatdrop.DeliveryHandoffTest
java -cp "$out" com.alroy.beatdrop.QrDeliveryTest
java -cp "$out" com.alroy.beatdrop.ManagedQrTest
java -cp "$out" com.alroy.beatdrop.QrRegistrationTest
java -cp "$out" com.alroy.beatdrop.DriveLinkAttemptTest
java -cp "$out" com.alroy.beatdrop.ManagedDriveHandoffTest
java -cp "$out" com.alroy.beatdrop.AccentColorTest
java -cp "$out" com.alroy.beatdrop.PhotosHandoffTest
java -cp "$out" com.alroy.beatdrop.ProviderActionPolicyTest
java -cp "$out" com.alroy.beatdrop.QrIdentityTest
java -cp "$out" com.alroy.beatdrop.PhotosSettingsAnchorTest
java -cp "$out" com.alroy.beatdrop.CameraEventPolicyTest
java -cp "$out" com.alroy.beatdrop.CapabilityTierTest
java -cp "$out" com.alroy.beatdrop.PreviewUpdateContractTest
java -cp "$out" com.alroy.beatdrop.OwnerWhatsAppTest
java -cp "$out" com.alroy.beatdrop.PhotosBackupHookTest
java -cp "$out" com.alroy.beatdrop.PhotosLinkSliceTest
java -cp "$out" com.alroy.beatdrop.DriveQueueTransferTest
python3 tests/muse_queue_check_test.py
python3 tests/theme_contrast_test.py
python3 tests/ui_typography_contract_test.py
python3 tests/link_status_wording_test.py
python3 tests/launcher_anr_test.py
python3 tests/preview_drive_manifest_test.py
python3 tests/store_preview_apks_test.py
bash -n scripts/check.sh scripts/device-smoke.sh scripts/xposed-runtime.sh \
  scripts/photos-qa-signed-in.sh scripts/photos-qa-persistent-emulator.sh
! grep -q 'android.permission.INTERNET' app/src/main/AndroidManifest.xml
# Camera button transport must never launch an activity: that paused
# Pixel Camera and reset filming on the physical device. It reaches
# BeatDrop over Binder (provider, bound-service fallback) instead.
! grep -q 'startActivity' app/src/main/java/com/alroy/beatdrop/CameraEventButton.java
grep -q 'android:authorities="${applicationId}.camera"' app/src/main/AndroidManifest.xml
grep -q '.CameraEventBrokerService' app/src/main/AndroidManifest.xml
# One-press updates: no silent/root install path may exist. Automatic
# check only notifies; the Install press hands the verified APK to
# the system installer, root or not.
! grep -rq 'installApk\|rootInstallCommand\|pm install' app/src/main/java/
# Store build (issue #220) stays clean by construction: Drive activity
# only, no updater/install permission, no broker components, and the
# store source set must never grow a privileged-command path.
grep -q '.DriveDeliveryActivity' app/src/store/AndroidManifest.xml
! grep -q 'REQUEST_INSTALL_PACKAGES' app/src/store/AndroidManifest.xml
! grep -rqE 'ProcessBuilder|Runtime.getRuntime' app/src/store/java/
grep -q "beatDropStore" app/build.gradle

python3 scripts/check-app-locales.py
