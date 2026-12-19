<div align="center">
<img src="docs/assets/banner.svg" alt="BeatDrop" width="100%">
  
**Capture the beat. Share the moment.**

[Product plan](docs/PRODUCT.md) · [Roadmap](docs/ROADMAP.md) · [Engineering](docs/ENGINEERING.md) · [Actions](../../actions)
</div>

BeatDrop is an Android media delivery manager. Record with your usual camera, match clips to recipients, and stop chasing links after the event. The primary workflow is marking local recordings and assigning recipients; timestamp matching is a retrospective helper for imported self-chat exports. Browse local videos, persist marks, review or play clips, and explicitly share one or multiple marked videos via Android. Backlog candidates can be marked too. BeatDrop does not upload videos or send them automatically.

Event mode filters new local videos after an explicit start. User-mediated Google Photos link association and WhatsApp drafts are included. Planned: automatic provider integration, recipient QR before backup and durable delivery queue.

**Product target:** one event and delivery flow, with a store edition that does not use Xposed and a GitHub edition with optional Xposed features. Once Google Drive confirms upload and a usable sharing link, the app can continue the route the organizer or recipient picked: QR registration, an email, or a reviewable WhatsApp or Instagram share. Muse is optional for Instagram delivery. Automatic Google Photos backup detection is [research, not a verified feature](../../issues/60).

Developed by [Eitan Alroy](https://github.com/alroy214). Project-wide license not yet selected.
