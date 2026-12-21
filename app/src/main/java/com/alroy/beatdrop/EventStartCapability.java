package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.os.SystemClock;

/** App-side issuance only. No external holder or IPC is mounted by this class. */
final class EventStartCapability {
    static final EventStartTicket TICKETS = new EventStartTicket();
    static final String ACTION = "com.alroy.beatdrop.START_EVENT_CAPABILITY";
    private static final String SCHEME = "beatdrop-event-start";
    private static final long VALID_FOR_MS = 10_000;

    private EventStartCapability() {}

    /** Create an internal, one-shot local session start; the ticket never leaves BeatDrop. */
    static PendingIntent issueForLocalStartRequest(Context context) {
        if (Looper.myLooper() != Looper.getMainLooper() || new EventStore(context).active()
                || !ready(context)) return null;
        String token = TICKETS.issue(SystemClock.elapsedRealtime(), VALID_FOR_MS);
        if (token == null) return null;
        Intent intent = new Intent(context, EventMonitorService.class).setAction(ACTION)
                .setData(Uri.fromParts(SCHEME, token, null));
        return PendingIntent.getForegroundService(context, 2, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
    }

    static Integer claim(Intent intent) {
        Uri uri = intent.getData();
        return uri == null || !SCHEME.equals(uri.getScheme()) ? null
                : TICKETS.claim(uri.getSchemeSpecificPart(), SystemClock.elapsedRealtime());
    }

    static boolean ready(Context context) {
        return EventPermissions.hasFullVideoAccess(context)
                && EventPermissions.hasEventNotificationsAvailable(context);
    }
}
