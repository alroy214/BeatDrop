# Explicit Event Start agreement

A separately built, cooperating caller can opt in by requesting the receiving app's
`<applicationId>.permission.REQUEST_EVENT_START` signature permission. This protects an
explicit, payload-free event start request, not media or account access. Use separately
owned components and the platform's normal signer checks; do not alter the camera's
package identity or add a general foreground-service exception.

`AuthorizedEventStartReceiver` requests an existing one-shot local start when BeatDrop's
video and notification prerequisites are already available. It does not launch any
activity, and the service remains private. Android's foreground-service checks still
apply, and a rejected request has no launch, permission-dialog, or retry fallback.

This change does not mount a sender in any camera app or assert a grant for a particular
ROM. Verify both an approved cooperating caller and rejection of an unrelated app, then
verify notification Stop and foreground-window retention on the intended image. A
release requires a separately validated, explicitly authorized sender.
