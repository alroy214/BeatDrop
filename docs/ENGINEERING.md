# Engineering & delivery
Reference: [Pointify workflow](https://github.com/alroy214/Pointify/blob/main/docs/DEVELOPMENT_WORKFLOW.md), [quality standard](https://github.com/alroy214/Pointify/blob/main/docs/CODE_QUALITY.md), [signing](https://github.com/alroy214/Pointify/blob/main/docs/SIGNING.md), [preview signing](https://github.com/alroy214/Pointify/blob/main/docs/PREVIEW_SIGNING.md).

- Keep core Java/Kotlin platform-independent; use typed state, repository boundaries, resource strings, single source of truth, named limits and regression tests. UI renders and launches platform intents.
- Reuse selected design tokens, adaptive navigation, update-channel handling, settings, diagnostics and CI as capsules only after provenance and license review.
- Current prototype minSdk 26, compile/target 35. CI runs one Android API 37.0 phone emulator, as requested by the owner. Older Android versions and tablets are not covered by routine emulator CI. The minimum SDK remains 26; compatibility outside API 37 is unverified.
- Fast gate: javac -Xlint:all -Werror, synthetic tests and manifest privacy check. Then Android lint, unit tasks and one optimized APK; SHA-256 verified by the single phone smoke job. Aggregate required-validation and concurrency cancellation remain mandatory. Smoke is not comprehensive instrumentation.
- PR preview package com.alroy.beatdrop.preview; separate stable package com.alroy.beatdrop. CI candidates debug-signed, not distribution releases. Permanent keys in protected environments; verify cert/package/version, publish direct APK and SHA256 only after checks. Main Preview and Stable share stable signing identity; PR Preview separate. Signing publisher is follow-up work; branch protection is active and requires required-validation.
- No credentials in PR CI. No user data in fixtures. No broad root hooks or unattended sends until explicit consent and verified narrow integration. Never retry ambiguous sends blindly.

Embedded module runtime gate extends the existing single API37 emulator after ordinary Standard smoke using the exact SHA-checked optimized APK. It verifies Xposed metadata, stock fallback, framework disabled, enabled self-hook after restart, process restart, disable/fallback and SELinux. Magisk and Vector are disposable lab dependencies only. No provider action is established by this test.

## Build with shared Android preferences

Run `bash scripts/bootstrap-shared-preferences.sh` from the repository root before opening the Gradle project or building locally. It downloads only the immutable policy source in `shared-preferences.rev`, verifies SHA-256 and caches it in the ignored `.gradle` directory. Gradle checks the same digest and never resolves this source over the network. An already verified cache works offline. Gradle's existing Android dependency setup is unchanged.

BeatDrop keeps its AppCompat locale persistence, translated resources and Material Views. The shared source decides supported locale normalization and wallpaper color capability; it does not render UI or read preferences. Keep the Pointify revision reachable until the pilot moves to a published library. Update the source pin and digest together only after the upstream JVM check is green.

The same bootstrap verifies the four renderer files in `shared-appearance.rev`. The native Settings screen hosts the canonical Pointify panel via a lifecycle-managed ComposeView; other screen layouts remain native. The app owns the strings, persistence and projection of colors into Java Views.
