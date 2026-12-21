# Pixel Camera Event Mode entry
The existing embedded Xposed module now includes the exact Pixel Camera package
(com.google.android.GoogleCamera). It adds an in-process, 48dp-tall BeatDrop
control to the normal camera activity, including the video-camera entry.
It does not intercept recording, change camera settings, request overlay permission,
or start an event without the existing BeatDrop event flow.
Secure/locked camera and external capture intents are excluded. The gray-and-white icon has no visible label. It uses one lower-bar slot centered a quarter of the safe viewport from the left,
between the outer-left and centered controls. If that slot is too small or blocked, the button stays hidden rather
than floating elsewhere. Exact Pixel Camera row alignment still requires a
physical check.
Pause/detach removes the view and resume restores it without duplicates.
The click opens the exact installed stable/Preview BeatDrop package with OPEN_EVENT.

Manual Pixel acceptance: update Preview, enable the new Pixel Camera scope in
LSPosed (only one BeatDrop module enabled), force-stop and reopen Pixel Camera.
Check portrait/landscape and photo/video modes, normal shutter/zoom/settings,
one BeatDrop button, and opening the event confirmation. Confirm the secure
lockscreen camera and external capture intents have no button. Capture a video
normally during an event and verify the existing notification flow.
Diagnostics: adb logcat -d -s BeatDropCamera (INSERTED, NO_CONTENT_HOST,
NO_SAFE_SLOT, INSERTION_ERROR). Real Pixel Camera hierarchy is not available in
the CI emulator, so placement remains subject to device acceptance.

## Camera from Google (Camera Go)

Preview also accepts the original Camera Go package `com.google.android.apps.cameralite` in explicitly selected Xposed scope. Pixel Camera remains available. Both reuse the same collision checks, secure-launch exclusions, and Preview START action. Stable does not attach to Camera Go. Package-policy tests are not a substitute for an installed camera UI test; no Camera Go APK is bundled or fetched by BeatDrop.
