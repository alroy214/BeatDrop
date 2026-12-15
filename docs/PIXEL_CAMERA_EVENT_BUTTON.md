# Pixel Camera Event Mode entry

The embedded Xposed module targets the exact Pixel Camera package
(com.google.android.GoogleCamera). The in-process button uses the original
BeatDrop logo's foreground paths in white, a circular gray background matched
to Settings when its drawable exposes a color, and no visible label.

The button is mirrored horizontally from the visible bottom-right Settings
control, at the same height and size. No upper/side floating slots are used.
If Settings is not recognized, the mirrored space is occupied, or the space
is outside safe insets, the module leaves the original camera unchanged.
It attaches to the camera content root, not to Android system navigation.

State policy:
- Photo mode: hidden.
- Video mode with an explicit visible start-recording control: shown and enabled.
- Recording or paused recording: shown, disabled. Recording evidence overrides
  any idle evidence. A selected video mode without a definite idle/recording
  signal also stays disabled.
- Secure/locked camera, external capture intents, no window focus: hidden.

The module checks live native UI IDs, selection and English/Hebrew accessibility
labels, refreshes on layout and every 250ms while attached, and rechecks before
launching BeatDrop. It does not intercept recording, change camera settings,
request overlay permission, or start an event without the existing flow.
Pause/detach removes the button and periodic callback.

Manual Pixel acceptance: update Preview, enable Pixel Camera scope in LSPosed
(only one BeatDrop module enabled), force-stop and reopen Pixel Camera.
Check photo -> video -> record -> pause -> resume -> stop -> photo. Verify
same-height left placement, gray/white logo, no text, one button, no overlaps,
and that recording cannot be interrupted by this button. Check repeated
recordings, portrait/landscape, camera reopen, lockscreen and external capture.
Verify idle button opens the existing event confirmation.

Diagnostics: adb logcat -d -s BeatDropCamera
(BOTTOM_BAR, MODE_HIDDEN, NO_SETTINGS_ANCHOR, MIRROR_OCCUPIED_OR_OUTSIDE,
INSERTION_ERROR). The exact Pixel Camera view hierarchy is not available in
the CI emulator. The ID/label matching and visual positioning require physical
verification; no claim is made that every GCam version exposes these controls.
