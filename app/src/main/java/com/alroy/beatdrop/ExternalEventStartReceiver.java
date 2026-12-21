package com.alroy.beatdrop;

import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Verified camera-to-Preview START only. No media operations or response data. */
public final class ExternalEventStartReceiver extends BroadcastReceiver {
    private static final String START = "com.alroy.beatdrop.REQUEST_EVENT_START";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT < 34 || !CameraStartApproval.available(context)
                || intent == null || !START.equals(intent.getAction())
                || !CameraStartApproval.allows(context, getSentFromPackage(), getSentFromUid())) return;
        KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isKeyguardLocked()) return;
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
