# Delivery channels

Status: app-side implementation in PR #56 (core model, persistence,
capture, link association, handoff export/import, phone drafts, local QR
state); mode plan below is the owner's direction (2026-12-17), with owner
decisions pending where noted. Related:
[PRODUCT.md](PRODUCT.md), [ROADMAP.md](ROADMAP.md),
[INTEGRATION_MODES.md](INTEGRATION_MODES.md), issues #3 (live event mode),
#5 (Google Photos / WhatsApp provider feasibility), #6 (QR resolver and
durable delivery queue), #55 (delivery channel plan) and #57 (personal
agent delivery operations).

## Goal

After filming or marking a clip, the recipient chooses how to receive it.
BeatDrop records one durable delivery item per clip and recipient, and the
resolver or provider link is delivered through the chosen channel once the
video is ready. Explicit recipient choice, explicit approval before sending,
no automatic send from inferred matches, provider adapters kept separate,
and honest delivery status: no launch, timeout or export can attest a
successful send.

## Modes and distribution

BeatDrop has one capture/registration core and two delivery builds. The
Xposed capabilities are an enhancement layer, never a dependency of the
core flow.

### 1. Regular event mode (capture and registration)

The owner starts an event service before filming. When a video ends during
the event, a notification opens the registration window while the
clip-to-recipient match is still fresh. The recipient registers by phone
number (WhatsApp), email, Instagram handle, or QR. QR registration is the
preferred, lowest-friction path: the recipient scans at the event and
chooses the delivery channel (WhatsApp, Instagram or email) on the resolver
page, so no identifier is collected face-to-face. Manual identifier entry
is the fallback when scanning is not possible.

### 2. No-Xposed mode (store build)

The store-distributable build. The owner uploads the finished video to
Google Drive; when the upload completes, delivery proceeds per the
registered choice:

- **WhatsApp:** a prefilled message is prepared and shared through a
  dedicated share/deep link to the recipient's number; the owner taps send.
  A self-forward variant (send the link to the owner's own chat, then
  forward inside WhatsApp, including to several chats at once) is tracked
  in issue #61 / PR #62.
- **Instagram:** the same user-mediated share, with an optional automation
  route through the owner's personal agent for the owner's own account.
  Agent automation is a personal workflow, not a store feature.
- **Email:** sent when the upload completes. Automatic sending needs a
  sender identity: Gmail API with the user's authorization, an owner-run
  backend, or the personal agent. Without one of those, the phone can only
  prepare a draft. This choice is an open owner decision.
- **QR:** the ready link is published to the QR resolver page. If the
  recipient registered there with a channel and identifier, that registered
  choice is executed (WhatsApp, Instagram or email as above); otherwise the
  page itself becomes ready. How registration data returns to the app or
  agent without exposing it is part of issue #6.

### 3. Xposed mode (GitHub-only build)

Everything in the no-Xposed mode, plus: an event button inside Google
Camera, tracking of video completion in Google Photos, the same
notification registration window, and optional automatic WhatsApp sending.
This build is distributed through GitHub only and is not submitted to app
stores. Xposed provider actions stay behind the feasibility gates in
[INTEGRATION_MODES.md](INTEGRATION_MODES.md); they can break with provider
app updates and automatic WhatsApp sending carries account-restriction
risk, so the core flow must remain fully usable without them.

### Sequencing

Build in this order, each step useful on its own: regular mode with
registration, queue and user-mediated shares; a small real-event test; the
QR resolver with registration; Drive-upload and email automation; Xposed
enhancements last.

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

Automatic transfer (#57): when a Drive link is confirmed and Muse is
connected in Settings, BeatDrop saves the ready queue payload as a
private (never shared) `beatdrop-delivery-queue-<millis>.json` file in
the owner's own Drive, using the same already-authorized `drive.file`
session as the video upload (Store build and official Preview both
carry Drive delivery; the default no-network build does not). Muse
reads those files through the owner's connected Drive, dedupes by item
id + link, matches each READY item to its Drive file id, and prepares
the Instagram or email message, sending only after owner approval of
the exact recipient and text. `scripts/muse-queue-check.py` is that
matching step; it never sends. WhatsApp items surface as ready-to-tap
drafts. The manual share-sheet export/import remains the fallback, and
the status file still returns by manual import.

QR flow (#6) is automatic on the happy path: opening the Queue
reserves an unreserved QR on the default Firestore resolver, publishes
it once its link is ready, and pulls encrypted registrations into the
queue. The origin/key dialog remains only as a manual retry route.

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
- Email sender identity for automatic sending (Gmail API authorization,
  owner backend, or personal agent only), and whether email ever uses a
  backend sender for general users.
- Identifier retention period in the local queue after delivery (resolver
  copies expire in seven days and are deleted on revoke).
- Build-flavor split for store vs GitHub/Xposed distribution, and which
  capabilities each flavor may advertise.

## QR local state vs resolver

Implemented locally: QR items move pending -> ready when a link is
associated, and pending/ready items can be revoked locally (no payload is
shown afterwards). Local revocation cannot revoke a provider URL already
copied.

Implemented in the #6 registration slice (Preview only; Stable has no
INTERNET permission): a deployed-contract resolver
(`resolver/vercel/`, Vercel Hobby + private Blob; self-hosted equivalent
in `resolver/server.py`) with recipient self-registration for WhatsApp,
Instagram or email. Identifiers are encrypted in the browser to a
per-QR key only BeatDrop holds, returned only to the owner capability,
and merged deduped into this queue with their consent timestamp.
Publishing the approved provider link makes the same QR ready; revoke
deletes registrations; everything expires after seven days. See
[QR_RESOLVER.md](QR_RESOLVER.md) for the audit of what did not work
before this slice and the exact contract.
