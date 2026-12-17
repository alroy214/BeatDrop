# Delivery channels

Status: local implementation in progress (core model, persistence,
capture, link association, handoff export/import, phone drafts, local QR
state); owner decisions pending where noted. Related:
[PRODUCT.md](PRODUCT.md), [ROADMAP.md](ROADMAP.md),
[INTEGRATION_MODES.md](INTEGRATION_MODES.md), issues #3 (live event mode),
#5 (Google Photos / WhatsApp provider feasibility) and #6 (QR resolver and
durable delivery queue).

## Goal

After filming or marking a clip, the recipient chooses how to receive it.
BeatDrop records one durable delivery item per clip and recipient, and the
resolver or provider link is delivered through the chosen channel once the
video is ready. Explicit recipient choice, explicit approval before sending,
no automatic send from inferred matches, provider adapters kept separate,
and honest delivery status: no launch, timeout or export can attest a
successful send.

## Channel choice, in order

1. **QR** (preferred). No phone number or handle is collected. An opaque
   random ID is generated locally before upload; the pending page becomes
   ready when the link exists. No media or contact data on the resolver.
2. **Instagram handle.** For the owner's personal workflow, the owner's
   personal agent sends the DM from the owner's connected account after the
   Google Drive upload is ready, with owner approval of the exact recipient
   and message. This is not automatically a feature for other BeatDrop
   users; any general-user integration must use official APIs and their
   restrictions, with Standard user-mediated sharing as fallback.
3. **Phone number (WhatsApp).** BeatDrop prepares a prefilled WhatsApp
   draft/deep link for the owner's one-tap send in Standard mode. There is
   no official API for an agent to send from a personal WhatsApp account to
   an arbitrary number. The WhatsApp Business API sends from a business
   number with opt-in and approved templates; adopting it is a separate
   product decision. Unofficial automation is not a delivery route.
4. **Email.** The owner's personal agent sends with owner approval, or the
   phone prepares an email draft as fallback. The queued/approved route is
   preferred so status is tracked.

WhatsApp self-forward fallback: any ready item can instead open a prefilled
WhatsApp draft to the owner's own number containing only the link; the owner
sends it to themselves and forwards it inside WhatsApp (including to several
chats at once). The owner's number is validated like a WhatsApp identifier,
stored only on the device in its own private preferences, shown masked, and
never included in the queue export. Launch follows the same contract as
other drafts: approval is persisted before launch, the outcome is unknown
afterwards (`REVIEW_REQUIRED`) until the owner confirms, and a launch
failure returns the item to `READY`. BeatDrop cannot verify the forward.

The capture UI shows exactly what identifier was captured and requires
explicit consent to use it for this delivery. Collect the minimum identifier
needed. Identifier retention after delivery is an owner decision; until it
is made, identifiers stay in the private local queue only and never enter
the repo, CI, logs or fixtures.

## Queue contract

One item per clip and recipient:

- clip identity (canonical local video URI) and, once uploaded, the Drive
  file reference;
- channel: `QR`, `INSTAGRAM`, `WHATSAPP_DRAFT` or `EMAIL`;
- identifier: none for QR, otherwise the normalized handle, international
  phone number or email address, plus the consent timestamp;
- link: absent until associated, then a validated resolver or provider
  link. Revoking the resolver does not revoke a provider URL already
  copied; UI copy must say so;
- state: `PENDING_LINK -> READY -> AWAITING_APPROVAL -> SENT`, with
  `REVIEW_REQUIRED` for any unknown outcome, `FAILED` only for a confirmed
  failure, and `CANCELLED` only before an attempt starts;
- deduplication key `video|channel|identifier`, attempt count and provider
  outcome reference when available. Explicit retry only; an unknown outcome
  requires owner reconciliation, never unattended retry.

Ambiguous matching between an uploaded file and queue items stops for
review and never sends.

## Muse handoff (owner's personal workflow)

BeatDrop has no INTERNET permission and the fast gate asserts that. The
first handoff therefore needs no network permission: BeatDrop exports a
versioned queue file through the Android share sheet or file picker, the
owner places it in the Drive ready folder alongside uploaded videos, and
the owner's personal agent matches uploads to queue items, prepares the
Instagram or email message with the resolver link, sends only after owner
approval of the exact recipient and text, and writes a status file back for
import. WhatsApp items surface as ready-to-tap drafts.

Adding in-app Drive upload (INTERNET permission, Google auth) is a separate
owner privacy and distribution decision, taken only if the share-sheet
handoff proves too much friction in real event use. The same decision gate
applies to in-app QR resolver sync.

## Non-goals

- No broad chat reading, credential collection or speculative automated
  sends. Accessibility/LSPosed provider actions remain separate feasibility
  gates under [INTEGRATION_MODES.md](INTEGRATION_MODES.md).
- No existence checks or contact discovery for handles, numbers or emails;
  validation is syntax only.
- No real recipient identifiers in tests or fixtures; synthetic data only.

## Open owner decisions

- Identifier retention period after successful delivery.
- Resolver link expiry default and which link types are accepted first
  (Drive, Photos, resolver).
- Queue export format and Drive folder layout for the handoff.
- Whether email ever uses a backend sender for general users.

## QR local state vs resolver

Implemented locally: QR items move pending -> ready when a link is
associated, and pending/ready items can be revoked locally (no payload is
shown afterwards). Not implemented: the resolver backend, pending-page
hosting, mapping sync, ownership auth and rate limiting. Those remain
issue #6 and need an owner network-permission decision before any in-app
sync; BeatDrop currently has no INTERNET permission. Local revocation
cannot revoke a provider URL already copied.
