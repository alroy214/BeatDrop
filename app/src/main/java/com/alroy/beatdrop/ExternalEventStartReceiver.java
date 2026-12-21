package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Preview's explicit local START-only API. No media operations or response data. */
public final class ExternalEventStartReceiver extends BroadcastReceiver {
    private static final String START = "com.alroy.beatdrop.REQUEST_EVENT_START";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!CameraEventPolicy.PREVIEW.equals(context.getPackageName())
                || intent == null || !START.equals(intent.getAction())) {
            return;
        }
        // Do not read extras, URI, sender-provided tokens, or any media reference.
        PendingIntent request = EventStartCapability.issueForLocalStartRequest(context);
        if (request == null) {
            return;
        }
        try {
            request.send();
        } catch (PendingIntent.CanceledException | IllegalStateException | SecurityException denied) {
            // Respect Android's foreground start decision. No activity, prompt, retry, or exemption.
            request.cancel();
        }
    }
}
