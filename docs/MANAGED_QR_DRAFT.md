# Managed QR draft (#6)

This combines the local delivery queue from #56 and resolver protocol from #58.
To exercise the opt-in client, build a **debug** APK with
`-PbeatDropManagedQr=true`. The default build and all release builds keep the
network-free manifest. No public resolver is created or configured by the app.

In Queue, open a QR delivery and choose **Set up a server QR**. Enter a trusted
test resolver origin and creation key. The app durably assigns a random remote
token and separate owner capability before the first request. Only an
acknowledged reservation exposes the stable waiting-page QR. After the owner
associates a provider link locally, a second explicit **Publish link to QR**
confirmation sends the link to that resolver. The same QR becomes ready once
the resolver acknowledges publication. There is no direct call to the provider
from this code. QR recipients cannot register contact or browser-push data.

Network operations are explicitly initiated from the Queue. If a request or
its response is lost, reopen the entry and retry; the pending state is retained
across restart. A failed publish is not “not published” or “published”; it is
unconfirmed. A revoke hides the QR locally immediately but is described as
confirmed only after the owner-authorized server readback. Do not claim to
revoke Drive sharing or a copied provider link. Existing local URNs and direct
provider QRs are unchanged, and existing older server reservations remain in
their original mode. There is no fallback to the old registration service.

The enabled debug variant can also transfer the already-confirmed #50 Drive
receipt directly. From a reserved QR, choose **Associate link → Use Drive
video link**. This carries forward the #50 flow: private upload, separate
confirmation for Drive link permission, then a separate confirmation to use
the existing link on the QR. The last step sends only that existing URL to the
resolver; it never starts another upload or issues another Drive permission
request. The Android activity is private to the app and the result is checked
against the precise QR delivery and local clip. Canceling that last step
returns no receipt. Paste-and-confirm remains available as before.

Validation uses synthetic Drive protocol responses, without Google calls. An
end-to-end Android run against a disposable TLS resolver and scheduling
background retries are still pending.

### Installed proof (disposable emulator only)

CI builds the opt-in package `com.alroy.beatdrop.managedqr` and its test APK
inside the device job, without uploading them. The test starts the real
resolver on runner loopback, creates a disposable TLS certificate, and
routes `localhost:443` through ADB reverse. Only the test process trusts
that certificate. It runs the installed production Android client from
reservation through acknowledged publication and revocation. It forces
one lost publish acknowledgment and one failed revocation readback and
checks both are kept unconfirmed until retry. It uses a fake Drive URL
and never opens that URL or calls Google. The release/default APK and
normal default-device checks still run separately.

To reproduce on a disposable userdebug Android emulator with ADB reverse,
Gradle 8.9, Android SDK 35, OpenSSL and Python 3:

```sh
gradle -PbeatDropManagedQr=true :app:assembleDebug :app:assembleDebugAndroidTest
ANDROID_SERIAL=emulator-5554 bash scripts/device-managed-qr-proof.sh
```
