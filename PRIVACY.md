# Privacy
The local prototype processes selected exports and video metadata on-device, with no media upload, analytics or background WhatsApp sending. If you explicitly choose Share video, Android hands only the explicitly selected videos to the app you choose, with temporary read access. The destination app may transmit or retain that video under its own rules. BeatDrop does not pass the inferred recipient, chat export, or unselected videos, and it cannot confirm delivery. Use only your own self-chat export. Do not put real exports in issues or CI. Future adapters require separate explicit authorization and privacy review; Optional QR resolver stores opaque capabilities, a Photos destination and explicitly opted-in recipient phone numbers for up to seven days.

Local marks store MediaStore URI references in private preferences, not video bytes. Clearing marks does not delete media.

Explicit recipient labels are stored in private local preferences. Recipient-group sharing hands only the group's marked videos to Android; the recipient label is not passed to the destination. Clearing marks does not clear recipient assignments; edit each video's labels to remove them.

User-pasted Google Photos sharing URLs are stored locally. They may grant access to anyone who has the link. Link sharing transmits only the chosen URL; local deletion does not revoke it in Photos. No clipboard monitoring, Google account access or media upload by BeatDrop.

An explicitly confirmed international recipient number and saved Photos link are passed to the chosen WhatsApp app only when opening a draft. No contact access, chat access, background sending or delivery confirmation.

Event mode stores local video URI identifiers for the baseline only. It launches the regular camera on explicit action and filters newly visible media on return. Ending the event removes its baseline. No background monitoring or media copying.

During an explicitly active event, a foreground service observes local MediaStore changes and shows a private ongoing count notification with a stop action. It does not read chats, copy files or run after event end. No automatic restart after process death or boot; resume manually.

The local delivery queue stores explicit video references, phone numbers, saved sharing links and user-reported outcomes in app-private preferences; no automatic WhatsApp send. Removing completed/cancelled history deletes the local entry, not the remote message.

Embedded LSPosed diagnostic uses only BeatDrop's own package scope and changes a local activation boolean; no external app hooks, data access, IPC, network or additional permissions. Standard functionality runs without LSPosed.

The explicit Photos link share target accepts untrusted text, validates one Google Photos URL and requires manual association with a marked local video. Selected recipients are local and drafts remain private until explicit WhatsApp launch. No private provider data access.

Experimental provider hooks are limited to exact Photos/WhatsApp packages, only activate for a verified BeatDrop caller and explicit action, stop on interaction/timeout/pause. Photos observes a single outbound clipboard write after its authorized Create link action, never reads clipboard history. WhatsApp checks the intended visible recipient and draft only, never reads message history. No credentials, unrelated content, remote logging or background auto-send.


Local QR identities are random UUIDs associated with MediaStore URI references. The direct link QR encodes only the explicitly saved Photos URL. Optional resolver requests use HTTPS only, with a separate owner capability. No resolver is deployed by default. Registered phone numbers are returned only to the owner app, and queued messages remain subject to explicit confirmation. Public QR access is by opaque token; revoke removes the redirect and registrations but cannot revoke a Photos URL already shared.

Optional web-push opt-in stores the browser subscription endpoint and encryption keys for the same expiring QR, not a browser identity, media or Google credentials. It sends a notification with the public opaque video URL after publication. Revoke deletes subscriptions; delivery is best effort. No contact numbers are sent to the push service.
