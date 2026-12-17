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

The tested #50 upload flow is not merged onto this branch. The draft accepts
its canonical Drive link through #56's existing explicit link association;
transferring that link from the Drive UI automatically and background
scheduling are not included. No code sends media, recipients or drafts.
