# BeatDrop Preview: local Event Start API

`ExternalEventStartReceiver` accepts an explicit broadcast with the action
`com.alroy.beatdrop.REQUEST_EVENT_START` from any app, without a custom caller
permission, signer match, or sender-specific dependency. Address the installed
BeatDrop Preview package and the receiver explicitly. The action is start-only:
there are no arguments, return payload, list/read/share/delete operations, or
access to an existing session. Android must allow the foreground start; this
API does not change background-start restrictions.

BeatDrop checks its own already-granted video and notification access, ignores
a request while a session is active, and uses its existing one-shot local
start and baseline path to monitor only newly appearing videos. The private
service displays the ongoing notification and its existing Stop action. It
does not open either app's screen or request new permissions. The caller does
not receive any media or session data. An installed application may request
a new session even without the camera button; this is intentional for Preview.

The existing Preview camera button sends this same public action. Its
behavior in a physical Google Camera session has not been verified. The
ordinary release does not enable the Preview integration receiver.
