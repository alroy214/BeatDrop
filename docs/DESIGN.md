# BeatDrop design — every button, why it exists

Principle: dance floor, tired, one hand, glance. One primary action per
surface, filled. Everything else outlined pill, same height, one line,
never wrapped. No hint where no hint is needed; channel difference is
icon + word in the choice itself. No dissertations in the app.

## Hierarchy
1. Filled = the next step (One video, Choose recipients, Install, Done).
2. Outlined pill = alternative (Event, Camera, Clear, Check root, Guide).
3. Icon circle = utility (Refresh, Settings gear, quick share per video).
4. Text row = navigation/setting (App language, mode selector segment).
Disabled = outlined, dimmed, still readable; never pale-on-accent.
Selected segment = filled + check; unselected = outlined. Exactly one
selected, matching the checklist below it.

## Home
- One video (filled): arm next video only. Hides while armed.
- Event (outlined): persistent event. Becomes Stop event (filled) while running.
- Camera (outlined): open video camera, never resets filming.
- Refresh (icon circle): reload library. Allow video access replaces it
  only when permission is missing — one label, one meaning.
- Marked only / Show new event videos: filters, checkboxes, secondary.
- Per-video quick share (icon): recipient choice for that video.
- Sticky bar (only when marked): Choose recipients (filled, widest),
  Share, By recipient (only when groups exist), Clear. Equal height,
  single line, aligned baseline. Share marked videos shortened to Share
  so nothing wraps.
- Bottom nav: Home, Queue, Settings. No Event tab — hero owns it.
  Pointify-style horizontal swipe moves between the three, same order;
  clear fling only, vertical scroll untouched.

## Share review
Horizontal mini-player cards, one per video: thumbnail with a
Pointify-style play/pause marker centered, seekbar under the video to scrub within it (also in the play-here mini player), name one line, Include
checkbox selecting what goes in the final send. One short summary
line. No numbered list, no single Preview button, no excess text.

## Recipient choice
Four icon+word rows: QR, Instagram, WhatsApp, Email. Dialog per channel:
title, one field, at most one hint, Cancel / OK pills.

## Queue
Delivery | Backlog segment. Row subtitle starts with state (e.g. Link pending) at the same start position/order in every row, then channel. Muse handoff actions outlined; manual
export/import in advanced details only.

## Settings (one Setup card)
- Mode segment Regular | Xposed is the one place the mode is named:
  no mode chip, no "Normal" bullet repeating it. Store build
  (Regular only): no segment, no module/root lines, no Check root.
- Setup is fully visible, never collapsed: hiding half of it concealed
  duplication instead of fixing it (Eitan, 26 Dec).
- Every Setup line is a detected fact, printed once, and nothing
  unverified reads as ready. Xposed mode only: module loaded/not
  detected, root (optional) state. Always: full video access,
  Ready to record / Not ready yet once, and the notifications
  switch. No scope/restart lines (manual flags nothing set; the
  guidance lives in the explanations), no link-source line checked
  before a link exists, no notification status line duplicating
  the switch.
- Every Setup line, the mode selector and the notifications switch
  carry an info button: explanation dialog, Copy explanation,
  Close. Detail lives there, not in longer lines.
- One switch standard everywhere (Setup, Updates): RowTitle label,
  switch at the end, check in the thumb only while on — an off
  switch never shows a check — whole row toggles where the row is
  the control. The notifications switch reads on only when Android
  allows notifications and the preference is on; turning it on
  without permission asks Android instead of painting it on.
- Check root shows only in Xposed mode; Guide always. Equal
  outlined pills. Root restart is automatic.
- Muse: one sentence, one Connect/Confirmed/Disconnect button.
- Updates: automatic check only notifies. Install filled = the single
  approval press, root or not; the verified APK then goes to the
  system installer. No silent or root install, never zero presses.

## Expand standard (one, everywhere)
Header row: title at start, chevron at end, whole row toggles,
chevron rotates 0 to 90 degrees in 200ms, content expands under the
header (MaterialUi.expandableSection). Queue Muse advanced details
uses it. Expansion is for secondary detail only — never to hide a
section that needs redesign; Setup is fully visible, no collapse.

## Unlink map (one pattern everywhere)
Every connection can be undone where it was made, same shape:
outlined pill, verb + object, confirm only when destructive,
state updates in place, no silent side effects.
- Muse: Disconnect Muse (Settings Muse card). Queue stays.
- QR / published link: Revoke QR (Queue item) unpublishes the
  link, deletes registrations, registration after revoke denied.
- Drive: Disconnect Drive (Drive screen) drops the session token
  and receipt; uploaded file stays in the user's Drive, link
  permission unchanged until they change it in Drive.
- Recipients: assign-recipients name list removed as legacy;
  delivery capture per channel owns recipients, Queue item
  removal unlinks them.
- Queue history: Remove history entry (Queue item).
- Marks: Clear marks (Home sticky bar), videos never deleted.

## Icon standard
One style everywhere: 24dp viewport, single-color filled glyph
(tintable black), same optical size in its container. Channel,
nav, play/pause and send icons share it; no white-on-transparent
or mixed stroke/fill sets. The BeatDrop send mark is the one
outlined exception, by design.

## Typography standard
One scale everywhere, no ad-hoc sizes: page/dialog title TitleLarge
bold (22sp), section and row titles TitleMedium (16sp medium), body
and hints BodyMedium (14sp), status messages BodySmall (12sp), status
and count chips LabelMedium (12sp), buttons LabelLarge (14sp medium),
and bottom tabs LabelMedium (12sp). Section and row titles share the
same token; all buttons share one token, including the marked-video
action row. Defined once in styles.xml / MaterialUi helpers and applied
in light and dark themes; screens never set their own text size, weight,
line spacing or letter spacing. All roles remain in scalable SP units.

## Alignment standard
Dialog content inset 24dp on every dialog, fields only through
MaterialUi.field (outlined, 16dp corners, same inset) — never a raw
EditText at the dialog edge. Horizontal alignment is start/end
relative everywhere (RTL and LTR mirror): paddingRelative and
marginStart/End only, textAlignment viewStart, field text padded
16dp horizontal / 12dp vertical inside the outline. Card padding 16, video row padding 16/14 with 72dp thumbnail and 16dp text gap,
button rows equal height and baseline, header pill centered.
Manual link paste is legacy: offered only where no automatic
Drive/Photos route exists in the build, never beside Drive.

## States
Running: hero title/body swap, Stop replaces starts. Waiting recipient:
only mode-filmed videos, dismissable. Unavailable: simply absent.

## At a glance
Focused remaining only: a screen shows what needs action now, not
everything that exists. Short hints, one sentence max visible.
Legible colors in every theme (contrast >= 4.5:1, user's palette kept).
Header on every page: floating centered pill, logo + BeatDrop +
page title one row, even internal spacing, soft shadow.
Per-video send button is the original BeatDrop mark (beat bars
launching a paper plane, ic_send_beatdrop; never a drop/teardrop
silhouette), never the generic share
glyph; icon 26dp centered in its 48dp circle, even breathing room.
Play marker glyph is dead center on the thumbnail (icon gravity set
for icon-only buttons, verified in screenshots).
Event is not a screen; hero sentence carries its state.
Before/after screenshots belong on the PR for UI changes.
