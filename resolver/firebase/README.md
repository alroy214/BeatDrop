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

## One-time project setup (needs the owner's Google sign-in)

1. Create a Firebase project (Spark, no billing) and a web app.
2. Enable Authentication → Anonymous sign-in (BeatDrop owner identity).
3. Create the Firestore database (production mode) and a TTL policy on
   the `expiresAt` field of the `qr` collection group.
4. Deploy from this directory:
   `firebase deploy --only firestore:rules,hosting --project <project-id>`
5. Put the project id + web API key into the app transport config and
   set the default QR origin to `https://<project-id>.web.app`.

Until step 5 lands, the app still points at the undeployed Vercel
origin and QR registration does not work live. Do not claim otherwise.
