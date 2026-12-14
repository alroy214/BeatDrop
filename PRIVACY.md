# Privacy
The local prototype processes selected exports and video metadata on-device, with no internet permission, upload, analytics or automated sending. If you explicitly choose Share video, Android hands only the explicitly selected videos to the app you choose, with temporary read access. The destination app may transmit or retain that video under its own rules. BeatDrop does not pass the inferred recipient, chat export, or unselected videos, and it cannot confirm delivery. Use only your own self-chat export. Do not put real exports in issues or CI. Future adapters require separate explicit authorization and privacy review; QR resolver stores only opaque ID and destination, not media or contact details.

Local marks store MediaStore URI references in private preferences, not video bytes. Clearing marks does not delete media.

Explicit recipient labels are stored in private local preferences. Recipient-group sharing hands only the group's marked videos to Android; the recipient label is not passed to the destination. Clearing marks does not clear recipient assignments; edit each video's labels to remove them.
