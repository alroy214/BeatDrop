# Reusable capsules
Keep each capability isolated with a typed contract, implementation, fake/test and provenance record. Core app may not depend on Pointify runtime or secrets. Initial inventory (planned, not imported code):
| Capsule | Candidate source / boundary |
| --- | --- |
| DesignSystem | Pointify theme, tokens, vector icons, adaptive nav; adapt brand |
| Updates | Pointify channel selection, version validation, release notes, install intent |
| Diagnostics | Local opt-in redacted diagnostics and export |
| ReleaseEngineering | Pointify gates, signing, preview and direct APK publication |
| Media | Android MediaStore, explicit event boundaries |
| Photos | Existing backup and user-authorized link provider |
| WhatsApp | Explicit self-chat import and recipient delivery adapter |
| QR | Random ID, pending/ready/revoked resolver |
For each actual reuse record source path, exact commit, license/attribution, changes and tests. No copying unrelated pointer engine.

Pointify reference snapshot reviewed: `372785b8fef1a524654cec4593047f495e8a8b0f` (PR #95). `engine/AdaptiveScalingService.kt`, `notifications/PointifyNotification.kt`, `engine/PointerTileService.kt`, `engine/EnablerStatus.kt`, `StudioAppearance.kt`, `StudioColorPicker.kt`. BeatDrop event monitor is an independent Java adaptation of the lifecycle/channel pattern, not copied pointer logic. No source transplant or license claim; full color picker and tile ports pending.

EventTileService independently adapts Pointify PointerTileService's active-state and lifecycle pattern; no pointer code transplanted.

Custom accent editor independently adapts Pointify StudioColorPicker and StudioAppearance behavior (HEX, RGB, HSV, contrast), using Java Views instead of Compose; no source transplanted. Exact Pointify reference SHA above.

Embedded Xposed module adapts the Pointify EnablerStatus fail-closed readiness pattern and modern API 102 packaging from the previously recorded PR #95 SHA. No pointer/system hooks or bridge code reused. Self-scope only.

Runtime gate independently adapts Pointify `enabler/integration/emulator.sh` at the recorded PR #95 SHA: pinned Magisk/Vector checksums, disposable API37 userdebug guard and restart/disable sequence. No pointer, system-server or provider hook reused. No production keys or physical device changes.

Android preferences pilot: consume the independently authored policy from [Pointify #281](https://github.com/alroy214/Pointify/pull/281), `2bc2c4d09716617eef82dc2c0e4f007927d07873` at `shared/android-preferences/src/main/java/com/alroy/foundation/preferences/PreferencePolicy.java`, using `shared-preferences.rev`. The digest-pinned source is prepared outside Gradle, not vendored, and no app-specific or backend code is reused. BeatDrop owns translations, theme adapter, persistence and Settings flow. Tracked as #2.
