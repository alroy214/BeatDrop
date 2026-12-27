# Integration modes and operating rules

## Capability tiers (owner spec 2026-12-23)

Everything is ready and visible in every tier: the same four recipient
options (QR, phone/WhatsApp, Instagram, email), the same queue, and the
detected tier shown in Settings and on the Event screen. Tiers only
change how the event service is prepared and where the link comes from.
This supersedes the 2026-12-14 "no generic root mode" note below: Root
is now a visible tier, but it still grants exactly one capability
(camera restart) and there is still no standalone Magisk module.

| | Normal (no root) | Root | Xposed |
| --- | --- | --- | --- |
| Camera button | No — tile/widget instead | No — tile/widget instead | Yes, in Google Camera / Camera Go (tap: one video, long press: persistent event) |
| Service preparation | Quick Settings tile (taps cycle one video → event → stop; subtitle names mode and next tap) and home-screen widget (state + one video / event / stop buttons), both without opening the app | Same as Normal | Camera button via the broker activity; tile/widget also work |
| Link source | Google Drive link, pending until captured (existing Drive handoff/link association) | Google Drive, as Normal | Google Photos link after backup finishes (existing Photos capture) |
| Instagram | Muse handoff from @eitansshots: queued in BeatDrop, sent by Muse only after the link is ready and the owner approves; the app never sends | Same | Same |
| Extra | Store build stays clean: no Xposed in the normal flow, no INTERNET permission, no new dangerous permissions | Explicit "Check root" in Settings only (passive su/Magisk presence is shown unverified; `su -c id` runs only after the owner's tap, with explanation). With a verified grant, "Restart camera to apply" force-stops Google Camera / Camera Go after confirmation so changed Xposed scope applies | Module-loaded status and scope guidance in Settings (scope: BeatDrop, Google Camera / Camera Go, Google Photos); restart camera or reboot after scope changes |

Detection is honest: module loaded → Xposed; passive root signs or a
verified/denied grant → Root (status text says which); otherwise
Normal, with root shown as not checked rather than absent. Recipient
capture and queue labels name the tier's link source and its
pending/ready state; Instagram queue items are labeled "Muse handoff
@eitansshots" with their approval state.

One APK, one library/queue/theme, replaceable provider adapters. Standard is always available; user can opt into Accessibility-assisted or LSPosed Enabler only after their capability checks pass. No mandatory root or Accessibility, and neither is silently enabled.
- Standard: MediaStore, regular camera, Android Sharesheet, Photos manual link association and WhatsApp prefilled drafts. Event-scoped background observation is shared by all modes.
- Accessibility-assisted: explicitly enable service, restrict package/event scope to Photos/WhatsApp; user-visible operations, explicit recipient/link verification, stop on ambiguity or version mismatch. Never collect unrelated chats or credentials. POC and distribution-policy review required; not implemented.
- LSPosed Enabler: optional module embedded in the same APK, narrow version-checked provider capability contracts, no root required by normal APK, safe disable and standard fallback. Self-scope activation diagnostic implemented; provider operations not implemented. Test on owner device; no system-wide hooks or speculative automated sends.
- Background: explicit event-scoped foreground service with stop action, MediaStore change observation, debounced refresh, no media copying, notification permission and battery behavior. Android 14+ implementation uses specialUse with a declared subtype; distribution eligibility remains to be reviewed. No boot persistence by default. No monitoring outside events. Quick Settings tile, notification channels for event/new clip/queue/errors, actionable open/stop/review, quiet mode and lockscreen privacy.
- UI: Material 3, light/dark/system, selectable color accents and dynamic wallpaper colors, custom color picker planned; settings, about, updates, diagnostics; support RTL, accessible controls, thumbnails, queue/history, empty and permission states.
- Delivery: durable per-clip recipient/link state, deduplicate, explicit retry, no false send/delivery confirmation, stable QR resolver with no media storage.

Owner decision 2026-12-14: no separate generic root mode or standalone Magisk module. Magisk/KernelSU may host LSPosed on the owner's device but grant no standalone BeatDrop capability. Standard, Accessibility and LSPosed Enabler are the only three planned modes. PR implements event foreground observation and ongoing notification with open/stop action; notification updates show counts, not recipient details. No boot restart, no automatic send. Quick Settings tile and separate new-clip/queue/error alerts remain pending.

Quick Settings implementation (updated 2026-12-23): the tile prepares the event service directly — taps cycle one video → persistent event → stop because the tile API has no long-press callback, and the subtitle names the current mode and next tap. The home-screen widget shows state with one video / event / stop buttons. Both refresh on every mode change (service start/stop, one-video auto-end, camera button, in-app controls). If a start cannot be issued from tile/widget, the Event screen opens instead of failing silently. Physical tile/widget validation pending.

Owner decision: embed the LSPosed module in BeatDrop itself, no separate Enabler APK. Modern libxposed API 102, compile-only, fixed self-only scope for both stable and preview application IDs, no system_server or other app scopes. R8 preserves the diagnostic ABI and module entry. Standard remains the active operational mode even when the self-test reports loaded. Real-device framework activation and provider feasibility are separate gates.

Actual Xposed runtime acceptance harness added to ordinary CI (same emulator, after stock smoke). Provider operations remain separate: no guessed private methods or claims until exact installed version and owner-controlled test evidence are available.

Provider handoff: explicit Android text share target, one validated Photos URL, select marked accessible clip, confirm association, optionally select existing international recipients to create deduplicated local drafts. No clipboard read, private provider hooks, auto-send or backup verification. Works with Standard independently of LSPosed. Actual provider internal APIs are still not established.

Experimental scoped provider actions: one explicit startActivityForResult with exact calling package, exact local URI or validated WhatsApp deep link. Photos attempts Share then Create link only when an exact visible Backed up indicator is present, accepts only a validated provider clipboard write during that attempt, and returns the link for explicit association. WhatsApp attempts a single Send only when exact recipient header ID/number and exact draft match; stays REVIEW_REQUIRED. Touch, pause, changed intent, ambiguous controls, timeout or unknown language/layout cancel. These are in-process UI hooks, not private backend APIs. No real provider version has yet been verified; no claim of reliable provider automation, backup or delivery. Standard fallback retained. Scope excludes system_server. The existing real Xposed CI tests self-scope only.

## Settings explanations (moved out of the app, 2026-12-24)

The app shows one active mode only — Regular or Xposed, with a Root
badge when root is granted — plus actions and a small link here. Root is
optional, never required and never a mode of its own.

- Regular: the Quick Settings tile and home-screen widget prepare one
  video or an event without opening BeatDrop. Tile taps cycle one video,
  then event, then stop. All four recipient options work; the link is a
  Google Drive link, pending until it is captured.
- Root (optional badge): adds restarting the camera to apply Xposed
  scope changes, and silent verified Preview updates. Everything else
  works as in Regular.
- Xposed: button inside Google Camera (tap: one video, long press:
  event) and a Google Photos link after backup finishes. In your Xposed
  manager, enable BeatDrop and scope it to BeatDrop, Google Camera /
  Camera Go and Google Photos. After changing scope, restart the camera
  or reboot.
- Instagram: Muse handoff from @eitansshots — queued in BeatDrop, sent
  by Muse only after the link is ready and the owner approves. BeatDrop
  never sends it itself. WhatsApp is a draft with the link; the owner
  presses send.

## Two final versions (owner spec 2026-12-26, issue #220)

BeatDrop ships as two separate builds from one codebase; the build
property selects exactly one, and the shapes are asserted on the built
APKs in CI (`scripts/verify-store-preview-apks.py`), not by intention.

| | Store | Root/Xposed (Preview) |
| --- | --- | --- |
| Build | `-PbeatDropStore=true` | `-PbeatDropPreview=true` (existing Preview lane) |
| Mode | Regular only: tile/widget start, no mode selector, no root check | Regular/Xposed selector, camera button, Photos link |
| Link source | Google Drive: any pending queue item (WhatsApp, Instagram, email, QR) can upload its video and capture the confirmed Drive link from the queue | Google Photos after backup (Xposed), Drive in Regular |
| Contains | Drive delivery (`drive.file` scope via AuthorizationClient), INTERNET | Xposed module (`META-INF/xposed`, BeatDropModule), camera broker, Preview updater |
| Must not contain | Xposed module metadata/classes, broker components, root code paths (`su`, root managers, force-stop), updater install permission — verified in the APK | — (full build) |

The Store build compiles the shared UI against inert stubs
(`app/src/store/java`) for the few tier/module APIs it references, and
`BuildConfig.STORE` gates the selector/root UI so R8 erases those
branches. It is mutually exclusive with Preview, the managed-QR proof
and the opt-in Drive Preview; combining properties fails the build.

OAuth gate, honestly: "any Google user can connect" depends on a
Google Cloud OAuth client registered for the Store package
(`com.alroy.beatdrop`) and the store signing certificate SHA, with the
`drive.file` scope consented per user through AuthorizationClient.
Until that client exists for the final signing key and a physical
sign-in/upload/link round-trip passes with a non-owner Google account,
any-user Drive delivery is implemented but not verified. The candidate
CI build is debug-signed and proves only the APK shape.
