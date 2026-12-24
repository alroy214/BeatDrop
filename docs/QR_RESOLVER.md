# Dynamic video QR contract

## Does QR work today? (audit, 2026-12-23, before #6 slice)

No — not end to end for a recipient. Exactly where it broke:

- There was no deployed resolver and no default origin/key in the app,
  so "Set up a server QR" asked the owner to type a trusted HTTPS origin
  and creation key for a server that did not exist.
- The local pending QR encodes a URN (`urn:uuid:…`), not a URL a
  recipient phone can open; the ready local QR encodes the provider
  link directly, so one QR never transitioned pending → ready.
- The app's server QR was contact-free by design: registration was
  rejected, so a recipient could not self-register a channel.
- The legacy server phone registration existed but the app never read
  it back; Instagram/email registration did not exist anywhere.
- Preview has INTERNET (updater), Stable does not. The updater feed is
  the GitHub Releases API — there is no existing server to reuse.

## Registration QR (#6)

Preview only (Stable keeps no INTERNET permission). In Queue, a QR item
reserves a waiting page on the resolver (default origin prefilled,
editable for self-hosting; creation key only for self-hosted servers).
BeatDrop generates a 256-bit public token, a separate 256-bit owner
capability and a per-QR P-256 key pair; only the public key leaves the
phone. The QR encodes `<origin>/v/<token>` once reservation is
acknowledged.

The recipient page offers: wait/bookmark, or register WhatsApp,
Instagram or email with explicit consent copy. The identifier is
encrypted in the browser to BeatDrop's public key (ECDH + HKDF-SHA256 +
AES-256-GCM, token as salt/AAD); the resolver stores ciphertext only,
never sees the identifier, and the public endpoint never returns
registrations. Opening the QR item (or publishing its link) fetches
registrations with the owner capability, decrypts on-device and merges
them into the delivery queue deduped by `video|channel|identifier`,
with the consent timestamp from the payload. Sending still needs the
normal per-item owner approval (`READY -> AWAITING_APPROVAL -> SENT`).

Publishing sends the already-associated, owner-approved Google
Photos/Drive link to the resolver; the same QR then opens the video.
Links cannot be swapped after publish. Revoke hides the QR and deletes
registrations server-side; it cannot revoke a provider link already
copied or change Google sharing. Everything expires after seven days.

Deployment: Firestore + Firebase Hosting on the free Spark plan
(`resolver/firebase/`), chosen 2026-12-24 instead of Vercel — deploying
there would have meant turning off the account's 2FA, so that path is
abandoned and `resolver/vercel/` is kept only as reference. Spark has
no Cloud Functions (Blaze + card), so clients use Firestore directly
and `firestore.rules` enforces owner-only publish/revoke/registration
reads; the recipient page is static Hosting. `resolver/server.py` is
the self-hosted equivalent with the same contract and is what the
device proof runs. Live deployment still needs the owner's Google
sign-in to create the Firebase project; see `resolver/firebase/README.md`.
Legacy contact-free (`reserve-qr`) and legacy phone modes keep working
for already-created QRs. See [managed QR draft](MANAGED_QR_DRAFT.md).
