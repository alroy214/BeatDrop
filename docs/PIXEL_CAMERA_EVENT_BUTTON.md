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
The click starts the event directly, with no confirmation dialog and no
activity launch: starting any activity from the camera, even a no-display
broker, pauses Pixel Camera and resets an in-progress video on the
physical device (Camera Go tolerates the pause, so the emulator proof
passed while filming broke). The gesture travels over Binder instead.
First a call to BeatDrop's exported provider
(`content://<applicationId>.camera`); package visibility hides that
provider from the camera apps and an explicit-authority call does not
bypass it, so BeatDrop grants that URI to exactly the two camera
packages whenever it is opened. If no grant is in force (for example
after a reboot before BeatDrop is opened) the call fails before
reaching BeatDrop and the button falls back to an explicit bound
service. Either way the broker verifies the calling camera (sole UID
owner, platform-installed Pixel Camera or Google-signed Camera Go,
module loaded, device unlocked), applies the gesture, and returns the
resulting mode plus, for a start, the one-use start command the visible
camera window sends. The legacy no-display broker activity remains
declared for compatibility but the button never starts it. Broadcast
sender identity is not exposed and SELinux denies local sockets
between apps, which rules those transports out.

Manual Pixel acceptance: update Preview, enable the new Pixel Camera scope in
LSPosed (only one BeatDrop module enabled), force-stop and reopen Pixel Camera.
Check portrait/landscape and photo/video modes, normal shutter/zoom/settings,
one BeatDrop button, and the event service starting directly with no dialog. While recording video, tap and long-press the button: recording must continue uninterrupted, the camera must never pause or leave the filming screen, and the button color must follow the mode (gray off, amber one video, green persistent). Confirm the secure
lockscreen camera and external capture intents have no button. Capture a video
normally during an event and verify the existing notification flow.
Diagnostics: adb logcat -d -s BeatDropCamera (INSERTED, NO_CONTENT_HOST,
NO_SAFE_SLOT, INSERTION_ERROR). Real Pixel Camera hierarchy is not available in
the CI emulator, so placement remains subject to device acceptance.

## Camera from Google (Camera Go)

For this project Camera Go (`com.google.android.apps.cameralite`) is
equivalent to Pixel Camera, one-to-one: same button, same collision checks,
same secure-launch exclusions, and the same trusted-broker start command in
both Stable and Preview. It is the real-path proof gate in the emulator.
The broker identifies Camera Go by Google's signing certificate
(SHA-256 `db49f9966730c4175d2c60f854eb3ae3ae3551de371ed0004254a5ecccf4f498`,
or its API 33+ rotation successor
`d101bcb3ffcc37aba66e3809aa19df8ffe7f1401d289e2628c14e1f618e69876`, both
verified on the owner-provided 3.8.482694574_release APK)
plus sole UID ownership, module loaded, and device unlocked; a same-named
sideload signed by anyone else is rejected. Pixel Camera is identified by
platform installation instead. No Camera Go APK is bundled with BeatDrop.
