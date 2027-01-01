# Selected-video private persistent recovery, isolated source candidate

Exact parent 14aae2254cb8c4c9df31aa190755108828a88dc5. Not mounted remotely.
The selected enrollment and automatic recovery path remains intentionally inert:
no trusted UI producer, selected-enrollment callback or scheduled worker is wired.
A separate explicit connection-only reconnect UI may verify the original account
for an already-admitted paused job or held lease. It does not enroll any clip,
run a transfer, rearm a lease, or create/share links. The existing manual transfer
and share paths retain their separate actions. This is not full continuous sync.

## Why old or unknown selected clips cannot be admitted
DriveVideoUpload.begin creates Drive files with only name and provider-generated
id; MIME and size are request headers. It has no appProperties, stable recording
nonce or local URI identity. The encrypted per-video journal contains the only
exact provider id. An absent journal/stage does not establish that an historical
upload did not happen. A bounded exact file lookup cannot reconstruct missing
identity, and a name/hash search would not establish ownership or nonexistence.
No such query is performed. Existing legacy behavior remains separate; this
candidate must not adopt a prior legacy stage or journal.

FreshSelection is a package-private trusted producer contract, not a proof
minted by a gallery chooser, UI boolean, MediaStore scan or local file absence.
Only an owner-controlled durable newly allocated URI + exact immutable final
fingerprint (before manual exposure) can supply it. That producer isn't present
yet (Muse owns recording). A manual selection of an arbitrary historical URI
cannot enable this enrollment without positive provenance. No misleading UI toggle.

## Admission
User explicitly confirms selected opt-in before async picker; confirmSelected
creates one nonblocking tap, captureSelected records worker epoch before picker
while rejecting displaced or consumed actions. reserveSelected verifies exact
current attempt, legacy absence under shared ownership, verified chosen Google
account, and stores a URI lease (selection, account, allocation, consent) before
bounded app-private stage. Consent is separate from allocation identity.
Stage is exactly one URI, max 512MiB and existing 1GiB aggregate, immutable
fingerprint verification; reuse exact completed temp after crash, never overwrite
an altered final. materializeSelected updates lease→PENDING job atomically with
confirmed readback. Missing/corrupt storage or ambiguous legacy evidence stops.
Legacy capture, routing, cleanup and admission cannot bypass lease. Old v2 read
compatible; v3 keeps ongoing consent and allocation identity; stopped lease
remains tombstone. The eventual merged future-recording schema will need one
coherent integration/migration; don't stack the independent experiments blindly.

## Recovery and stopping
Screen opportunity coalescer accepts only explicit visible-video reopen or
unvalidated→validated network edge; duplicate notifications do not create work.
Ticket is single-use and invalidated on close or network loss. capturePending
reads exact active lease or PENDING ongoing job and remembered account only.
No chooser, no resolution, no PAUSED/REVIEW automatic rearm. Reconnect callback
checks unchanged epoch/owner/ticket before/after provider identity proof; token
is ephemeral. Queue sessions are private-only and exact selected URI; existing
private transfer verifies exact reservation, bytes, ownership, and no duplicate
POST. Separate explicit existing manual reconnect is required for link consent.
Explicit disconnect (including leased URI) pauses jobs and retains lease.
Opt-out uses immediate disconnectTap fence then durable stopSelected to
clear ongoing consent, pause job or hold lease. Exact original owner and fresh
affirmative consent can rebind only the same held lease/allocation. A paused
job requires exact original affirmative manual retry. No automatic delete or ACL.
No boot, polling or background scan. No real OAuth/provider testing.

## Remaining work
Trusted producer attestation; readable/visible UI default-off consent and
status with truthful disabled state for unknown sources; Activity lifecycle /
validated network callback (only when visible); native Android compilation and
device testing, actual real Google authorization/account and exact end-to-end
acceptance. This source is not production-enabled and not suitable for remote
mount until #248 reconciliation and independent review.

Selected-origin execution is checked before staging/journal access and again
for each provider exchange. Generic account reconnect can never run or rearm a
selected-origin job, including PENDING after an explicit retry and opt-out.
A current selected-private opportunity or exact affirmative retry for that URI
is mandatory. A completed upload may be checked for a link only by the
separate exact manual tap and existing sharing consent route.
Account-null direct manual retry remains HOLD: reconnect the original account
explicitly before a new affirmative retry; no implicit pickup, no auto rebind.
