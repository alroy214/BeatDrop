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
