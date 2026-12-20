package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Explicit request from a cooperating caller that Android has granted our signature permission. */
public final class AuthorizedEventStartReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !"com.alroy.beatdrop.REQUEST_EVENT_START".equals(intent.getAction())) {
            return;
        }
        // The manifest enforces the caller permission before Android delivers the request.
        // No caller-supplied extras, component, token, URI, or media are used.
        PendingIntent request = EventStartCapability.issueAfterExplicitSetup(context);
        if (request == null) {
            return;
        }
        try {
            request.send();
        } catch (PendingIntent.CanceledException | IllegalStateException | SecurityException denied) {
            // Android can still deny a foreground start; do not open an activity or fall back.
            request.cancel();
        }
    }
}
