# BeatDrop QR resolver on Vercel (#6)

The Preview deployment of the QR resolver: one serverless function
(`api/handler.js` + `lib/core.js`) and a private Vercel Blob store.
Chosen because the owner's Vercel account already exists on the free
Hobby plan — no credit card, no new signup. Hobby Blob allowances
(1 GB storage, 10k simple + 2k advanced operations/month at time of
writing) fit personal Preview use; exceeding them pauses Blob rather
than billing. The updater feed is the GitHub Releases API, so there was
no existing server to reuse.

## What it does

- `POST /api/reserve/<token>` — BeatDrop reserves a QR with a per-QR
  P-256 public key and a separate owner capability (only its hash is
  stored). No creation key unless `BEATDROP_CREATE_KEY` is set.
- `GET /v/<token>` — recipient page: wait/bookmark, or register a
  WhatsApp number, Instagram handle or email with explicit consent.
  The identifier is encrypted in the browser to BeatDrop's public key
  (ECDH + HKDF-SHA256 + AES-256-GCM); the resolver stores ciphertext
  only and cannot read it.
- `POST /api/register/<token>` — stores one encrypted registration
  (max 50 per QR, rate limited per IP).
- `GET /api/owner/<token>` — owner capability required; returns the
  encrypted registrations for BeatDrop to decrypt on-device into queue
  items. The public endpoint never exposes them.
- `POST /api/publish/<token>` — owner publishes the approved Google
  Photos/Drive link (allowlist only, idempotent, cannot be swapped).
- `POST /api/revoke/<token>` — hides the QR and deletes registrations.
- Everything expires seven days after reservation. Revoking cannot
  revoke a provider link that was already copied.

Blob pathnames contain only `sha256(token)`. Rate limits are
per-instance and basic; expiry, caps and the link allowlist bound abuse.

## Deploy

Project root is this directory. It needs a **private** Blob store
connected to the project (the SDK then authenticates via OIDC /
`BLOB_STORE_ID`). No other environment variables are required;
`BEATDROP_CREATE_KEY` optionally gates reservation for self-hosting.

The same contract is implemented by the self-hosted Python resolver in
`../server.py` (SQLite, creation key required there), which the Android
device proof exercises. Keep the two in sync; `lib/page.js` is the
source for the recipient page and `../registration_page.py` is its
generated copy.

## Tests

```sh
node --test test/core.test.js
```

In-memory store, real WebCrypto encryption, full
reserve → register → publish → owner fetch → revoke flow.
