# BeatDrop QR resolver on Firestore (#6)

Chosen 2026-12-24 instead of Vercel (deploying there would have meant
turning off the account's 2FA; that path is abandoned).

Spark plan, free, no card. Cloud Functions are Blaze-only (card
required), so there is no server code: clients talk to Firestore
directly and `firestore.rules` is the enforcement.

- `hosting/` — recipient page, served by Firebase Hosting at
  `/v/<token>` (rewrite to `index.html`). Reads the QR doc and creates
  a registration over the Firestore REST API. The identifier is
  encrypted in the browser to the per-QR P-256 public key (same
  ECDH + HKDF-SHA256 + AES-256-GCM as the Vercel page); Firestore
  stores ciphertext only.
- `firestore.rules` — `qr/{sha256(token)}` is publicly gettable while
  live (no identifier, no owner secret in it); only the owner's
  anonymous-auth uid can publish (once, allowlisted Photos/Drive link,
  immutable), revoke, and list/delete registrations. Registrations are
  create-only for recipients, exact shape, bounded sizes. Everything
  is denied past `expiresAt` (max seven days); enable a Firestore TTL
  policy on `expiresAt` to delete expired docs.

## Project (created 2026-12-24)

Project `beatdrop-qr`, Spark free plan, no billing. Anonymous Auth
enabled (BeatDrop owner identity), Firestore production mode in
me-west1, web app `beatdrop-qr-web`. The app transport config
(`ManagedQr.DEFAULT_ORIGIN` = `https://beatdrop-qr.web.app`) and the
public web API key are in the app; access is enforced by
`firestore.rules`, not by hiding the key.

Deploy from this directory:
`firebase deploy --only firestore:rules,hosting --project beatdrop-qr`

TTL limitation (verified live 2026-12-24): a Firestore TTL policy
cannot be enabled on this Spark project without billing
(PERMISSION_DENIED, billing disabled), and billing stays off. Rules
deny all recipient access past `expiresAt`, so expired QRs are dead
even if their docs remain. The app cleans up itself: revoke deletes
the registrations and the QR doc, and a pull after expiry deletes
leftover registrations and the QR doc. A QR whose owner never opens
BeatDrop again can leave ciphertext-only docs behind past expiry;
they are unreadable (rules deny, identifiers were only ever
ciphertext) but not auto-deleted.
