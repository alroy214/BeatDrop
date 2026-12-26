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

## Recipient choice
Four icon+word rows: QR, Instagram, WhatsApp, Email. Dialog per channel:
title, one field, at most one hint, Cancel / OK pills.

## Queue
Delivery | Backlog segment. Muse handoff actions outlined; manual
export/import in advanced details only.

## Settings (one Setup card)
- Mode segment Regular | Xposed: clear selected state, checklist matches.
  Store build (Regular only): no segment, no root/module status lines,
  no Check root — Guide stays. Queue pending items offer Drive first.
- Status bullets: what's running (mode, root, module, link, video,
  notifications, ready to record) — one line each, dot = active.
- Checklist: auto-detected checks disabled-checked; manual checks toggle.
- Check root | Guide: equal outlined pills. Root restart is automatic.
- Muse: one sentence, one Connect/Confirmed/Disconnect button.
- Updates: automatic check only notifies. Install filled = the single
  approval press, root or not; the verified APK then goes to the
  system installer. No silent or root install, never zero presses.
- Setup second part (mode segment, checklist, Check root | Guide)
  collapsed by default behind a chevron row; status bullets above it
  stay visible. "Ready to record" prints once, not per permission.

## States
Running: hero title/body swap, Stop replaces starts. Waiting recipient:
only mode-filmed videos, dismissable. Unavailable: simply absent.

## At a glance
Focused remaining only: a screen shows what needs action now, not
everything that exists. Short hints, one sentence max visible.
Legible colors in every theme (contrast >= 4.5:1, user's palette kept).
Logo sized in header beside name, uniform all screens.
Event is not a screen; hero sentence carries its state.
Before/after screenshots belong on the PR for UI changes.
