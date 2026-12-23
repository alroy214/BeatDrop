# Managed QR resolver

Two deployments of the same contract (#6): `vercel/` is the Preview
resolver (Vercel Hobby + private Blob, recipient registration encrypted
to BeatDrop's per-QR key); this directory's `server.py` is the
self-hosted equivalent (SQLite, creation key required) and what the
Android device proof runs. Registration mode: reserve with a P-256
`publicKey`, recipients POST ciphertext to `/api/register/<token>`, the
owner capability fetches it from `/api/owner/<token>`. Legacy
contact-free and legacy phone modes below keep working for old QRs.
Optional lightweight Python 3 service; no Google credentials, media storage, or WhatsApp account on the server. Bind to localhost behind a TLS reverse proxy with request-size limits, IP rate limiting, and a persistent private SQLite volume. Set BEATDROP_CREATE_KEY to a random 32+ character secret; configure that key and the HTTPS origin in the photographer's BeatDrop app. Never commit the key. Keep the DB outside the repository and purge expired rows periodically (requests also purge expired rows). Restrict access to the database and TLS termination logs. Public QR tokens are opaque capabilities; anyone with the QR can view its ready link. Owner capability is a distinct random secret.
The QR opens the pending registration page, which automatically redirects to the real Photos link when published; opt-in phone numbers are returned only to the owning app. The app prepares one durable queue draft per consenting number. No automatic WhatsApp delivery is claimed: an approved WhatsApp Business delivery integration or explicit foreground user confirmation is necessary. The web page works without a phone number; if closed, reopening the same URL after publishing opens the video. No server-side video uploads, no anonymous owner writes.
Run `cd resolver && python3 -m unittest -v`. Run the service with `BEATDROP_CREATE_KEY=... BEATDROP_DB=/private/beatdrop.sqlite3 python3 server.py`. A public HTTPS deployment is not provided by this commit.

Optional automatic browser delivery: install `pip install -r requirements.txt`, configure a VAPID key pair (`BEATDROP_VAPID_PUBLIC`, `BEATDROP_VAPID_PRIVATE`, `BEATDROP_VAPID_SUBJECT` as a mailto contact). The pending page offers an explicit notification opt-in on compatible browsers. After the owner app publishes the Photos link, a durable SQLite outbox retries browser push and the notification opens the same video URL. No delivery before publish. Push is best effort and OS/browser support varies; WhatsApp still uses the app-managed review queue. No VAPID keys are committed. Test uses a synthetic push transport.

### Contact-free QR sync contract (#6, draft)

Use the existing trusted HTTPS origin and generate a separate random public token and
owner capability (32 bytes each, base64url without padding). Persist these locally
per clip before network work; do not send an Android content URI or a delivery row.
An existing /v/<token> URL retains its original mode. An older server fails the new
route; the app must not silently fall back to legacy contact registration.

| Action | Request | Expected result |
| --- | --- | --- |
| Reserve | POST /api/reserve-qr/<token>, owner and creation headers, body {} | reserved=true, qrOnly=true |
| Check owned state | GET /api/owner/<token>, owner header | ready, revoked and qrOnly booleans, empty recipients |
| Publish | POST /api/publish/<token>, owner header, body {"link":"..."} | ready=true; retries of the same URL are safe; a different URL fails with 409 |
| Revoke | POST /api/revoke/<token>, owner header, body {} | revoked=true; retry plus owner readback confirms even if the first response was lost |

Only show/share /v/<token> after acknowledged reservation. The page waits and opens
the approved provider link when available. It does not collect phone numbers or
browser subscriptions; both registration API paths reject these tokens. Consent
and provider sharing remain explicit, local app decisions. Revocation blocks the
resolver URL during its lifetime, not copies of the provider link or Drive sharing
permissions. Keep a terminal revocation record locally, and never reuse a token,
including after the server's existing seven-day expiration window. The server does
not fetch the provider link or host video bytes.

Before enabling a live endpoint, enforce transport TLS and route rate limits at the
reverse proxy and review the app wiring. The local regression uses loopback and a
synthetic Drive URL; it does not visit or modify Google Drive/Photos.
