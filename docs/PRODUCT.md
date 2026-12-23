# Product brief
**Goal:** make sharing recorded videos quick and easy. Mark recordings, assign recipients, then share. Timestamp matching is only a retrospective Backlog helper, not the primary workflow.
- Live: explicit event mode, Quick Settings tile, regular camera, nonblocking prompt. Outside an event no automatic QR or capture. Choose QR, phone, known dancer or later.
- Backlog: import own self-chat export, pasted text or screenshot (local OCR planned). Match timestamp/date/time zone against local videos; support cloud-only clips later if a lawful provider path exists. Show thumbnails, ambiguity and explicit approval. No automatic send from suggested matches.
- Dancers: optional names, multiple recipients per clip, no mandatory contact creation.
- Queue/history: durable state, deduplication, cancel, safe retries and confirmed outcomes. Unknown send outcome requires reconciliation.
- QR: generate an opaque cryptographically random ID locally before upload; sync mapping when online; pending page becomes ready when link exists. No video upload to BeatDrop. Revoking the resolver does not revoke a Google Photos URL already copied.
- Standard: no root required; explicit import and user-mediated share.
- Enhanced: isolated, opt-in adapters for Google Photos and WhatsApp; physical-device feasibility pending. No broad chat or credential collection.
- Design: Material 3, adaptive nav, light/dark/system, optional dynamic color, RTL, accessible text, vector icons, stable screen layout, clear empty/loading/error states.
- Navigation: four tabs — Home (session hero, videos needing recipients, recent videos with thumbnails; tap chooses recipients, long-press reviews), Event (camera-button gestures and permissions), Queue (delivery states, with Backlog as its second mode), Settings. Each finished video in an active session posts its own notification opening recipient capture for that clip; links stay pending until the Google Photos upload/link is captured.

Three integration modes share one APK and core: Standard (no root), optional Accessibility-assisted, optional LSPosed Enabler. Enhanced modes require actual capability checks and explicit user enablement. See [integration modes](INTEGRATION_MODES.md).

No standalone Magisk or generic root mode; shared event monitoring, notifications and queue are standard capabilities.

LSPosed is embedded in the main APK, not separately installed. It remains optional, and the activation diagnostic is not proof of provider capabilities.
