# Product brief

## Goal

Film with your usual camera, let people choose how to receive their clip, and get it to them when it is ready without chasing links after the event. This document describes the **product target**, not features guaranteed in a current build.

## Shared event flow

1. Start Event mode explicitly before filming, including from the Quick Settings tile when available. Without an active event, do not prompt for recipients or generate a QR automatically. A background service watches for clips from that event; a notification prompts the organizer when a recording finishes and opens the recipient screen. Recording finished does **not** mean the clip was backed up or uploaded.
2. Add a phone number or email, choose Instagram, present a QR, or leave the clip for later. The QR entry points are **registration**, **Instagram message**, and **a WhatsApp/Instagram messaging choice**.
3. Keep the clip and the chosen route associated, even if the recipient registers before the upload is ready. The QR resolver stores a mapping, not the video. Keep registration pending until there is a confirmed link; revoking the resolver does not revoke a separately shared provider link.

## Store edition (no Xposed)

- The organizer can upload the clip to Google Drive. After Drive confirms the upload, continue with the chosen route. A private upload and a usable sharing link are separate states.
- **WhatsApp:** prepare a prefilled message for the chosen number and open the dedicated share path. The sender sends it.
- **Instagram:** prepare the share for the chosen account; offer optional, explicitly authorized Muse automation.
- **Email:** send the agreed email after upload and link readiness, only for the selected recipient and channel. No send from inferred matches.
- **QR:** make the existing QR resolve to the confirmed link and process any registration through the recipient's chosen Instagram, WhatsApp, or email path. Avoid duplicate processing on reconnection or retry.

## GitHub edition (optional Xposed)

Includes the same event, Drive, notification, and registration flow. The optional Xposed features are a button in Google Camera, per-clip Google Photos backup detection, and an optional automated WhatsApp route. The notification still opens the recipient screen. Do not treat the end of a recording, the presence of a running service, or an empty queue as proof of backup. [Issue #60](https://github.com/alroy214/BeatDrop/issues/60) tracks the backup test. Provider automation remains subject to explicit authorization and verified compatibility. No Xposed dependency or hooks in the target store build.

## Guardrails and supporting features

- Record capture, backup/upload, link readiness, registration, and delivery as separate states. Do not show “sent” unless confirmed. Preserve a durable queue, deduplicate sends, allow cancellation, and reconcile unknown outcomes before retrying.
- Backlog timestamp matching is retrospective and a suggestion only. It uses an explicitly imported self-chat export or pasted text, lets the organizer disambiguate by timestamp, date and time zone, and requires review. Screenshot OCR and cloud-only matching remain separate work. Preserve local review, multiple recipients without mandatory contact creation, and explicit sharing. No broad chat, clipboard, or credential collection.
- Keep the Material 3 design, adaptive navigation, RTL, accessibility, light/dark/system themes, and clear loading, empty, and error states.
- Existing preview builds may expose optional accessibility or LSPosed capability checks; the readout is not proof that an external provider integration works. No standalone Magisk or generic root edition is planned. See [integration modes](INTEGRATION_MODES.md).
- Existing build implementation and the target editions may differ. See the [engineering notes](ENGINEERING.md) and [roadmap](ROADMAP.md).
