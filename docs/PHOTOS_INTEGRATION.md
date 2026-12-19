# Google Photos integration
First implementation: explicitly open installed Google Photos, create a link for an existing backed-up clip in the Photos UI, paste and associate it with the exact local clip, then share text only. No file upload initiated by BeatDrop. Local link removal does not revoke a link in Photos. Syntax validation is not proof of backup, ownership, contents or accessibility.
Google removed Library API sharing scopes and shared-album operations on 2025-03-31. See https://developers.google.com/photos/support/updates and https://support.google.com/photos/answer/6131416. Picker API is for user-selected media, not an arbitrary backup lookup or sharing-link generator.
Physical Pixel POC still required: exact same clip, existing backup, Create link, paste, recipient-side playback, revoke in Photos, absent app and offline behavior. Enhanced automation must be isolated and validated separately. Do not silently upload duplicate media or claim automatic links are supported.

## Backup-finished hook, slice 1 of #93 (log-only)

Goal flow: BeatDrop active while filming, video-end notification,
recipients entered, then BeatDrop waits for the Photos backup to finish
before obtaining a Photos share link (slice 2) and delivering it
(slice 3). Slice 1 only detects and logs backup completion; it creates
no link and sends nothing.

Static analysis of Photos 8.4.0.1038368332 (9 dex files) found the
per-item success broadcast: the backup session writes state FINISHED
plus the server media key, then broadcasts an upload-result object
carrying the dedup key, the local content Uri and the media key to
registered listeners. Failures never broadcast. The aggregate
"Backup complete" notification is a separate path and is not used.

Implementation: `PhotosBackupHook` runs only in the Xposed module path
inside the Photos process; the store build never installs it. DexKit is
not a dependency (it would add a native library to every build), so
`PhotosDexScanner` parses the Photos APK dex files in-process on a
background thread and `PhotosBackupResolver` resolves the broadcast by
stable string anchors only: the result class `toString()` prefix, the
dedup-key wrapper `toString()` prefix, and the `BackupSession`,
`ItemUploadDbProcMgr` and `BackupStatusOperations` log tags, plus
signature shapes and a caller cross-check. Obfuscated names are never
hardcoded. If any anchor is missing or ambiguous, nothing is hooked and
one warning is logged (fail closed). Verified against the real
8.4.0.1038368332 APK: scan of 74,282 classes resolves uniquely to the
listener interface, result class, upload-result type, media-key type
and five listener implementers, each of which is hooked.

On broadcast, the original listener runs first; extraction then happens
on a background thread and logs one line: dedup key, local content Uri,
media-key presence (boolean only; the key value is never read),
locked-folder and local-private flags. Nothing throws into Photos and
the backup thread is never blocked.

Still unverified: on-device firing with the correct Uri for a known
video, no firing on a deliberately failed upload, preview/edited/
duplicate/locked-folder/account-switch behaviour, ART inlining of
listener methods, and anchor stability across Photos updates. No link
creation or sending exists in this slice.

## Link capture and association, slices 2-3 of #93

Driving Photos' internal envelope/link-sharing tasks directly is not
provable from static analysis alone. In Photos 8.4.0.1038368332 the
envelope task takes an account id plus a large Parcelable parameter
object (collection/media-list contents, source collection, flags) and
runs through Photos' task framework; constructing that object safely,
binding the right account, and reading its result bundle can only be
established with device evidence. Slice 2 therefore implements the
fallback: capture the link Photos itself produces in its normal share
flow. `PhotosLinkResolver` resolves the link-share result class and
its receivers by stable anchors only (the result `toString()` prefix,
the share-extra key, the refinement view-model log tag), fail closed
on ambiguity; verified against the real 8.4.0 APK, resolving to the
two refinement receivers. `PhotosLinkCaptureHook` records only that a
valid link was captured; the link value is never logged and does not
leave the Photos process yet, because no device-verified handoff to
BeatDrop exists.

Slice 3 association is pure queue logic: `PhotosLinkAssociation`
binds a captured Photos link to every pending delivery item for the
exact clip Uri whose backup finished, reusing the existing queue and
approval flow. Ineligible events (no media key, locked folder,
local-private), non-Photos links, zero pending items, and conflicting
links already bound to the clip all change nothing. No new sending
automation was added.

Still unverified: everything on-device, including whether the
internal tasks can be driven directly (the preferred route once a
test device shows the parameter object's real contents), recipient-
side link playback, and revoke.

## Signed-in CI proof gate

Owner decision: the proof device is a CI emulator with Xposed and the
disposable Google test account, not a personal phone. The
`photos-qa-signed-in` workflow is manually dispatched, main-only and
environment-protected, reuses the API 37 emulator and Xposed runtime
from device-smoke, signs in via UI automation with secrets read only
from env vars, pushes a synthetic video, enables backup, and asserts
the slice-1 hook log line for that exact Uri. It stops without retry
on any Google challenge and uploads nothing from the signed-in
session. Known blockers: the API 37 image may not ship Photos (the
API 35 image does, but the Xposed runtime script requires API 37),
and Google may challenge automated sign-in from CI. Either is a
failed gate to report, never to work around.
