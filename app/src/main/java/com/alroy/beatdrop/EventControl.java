package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * Prepares or stops the event service without opening the app: the Quick
 * Settings tile and the home-screen widget (normal tier) drive the same
 * one-shot capability start as the camera button. Callers are on the main
 * thread (tile/widget callbacks). Returns false only when the start could
 * not even be issued, so the caller can fall back to the Event screen.
 */
final class EventControl {
    private EventControl() {}

    static boolean apply(Context context, EventMode target) {
        EventStore events = new EventStore(context);
        if (target == EventMode.OFF) {
            events.stop();
            context.stopService(new Intent(context, EventMonitorService.class));
            refreshSurfaces(context);
            return true;
        }
        if (events.mode() == target) {
            refreshSurfaces(context);
            return true;
        }
        PendingIntent start = EventStartCapability.issueForLocalStartRequest(context, target);
        if (start == null) return false;
        try {
            start.send();
        } catch (PendingIntent.CanceledException | IllegalStateException
                | SecurityException denied) {
            start.cancel();
            return false;
        }
        // The service persists the mode once its baseline is read and
        // refreshes tile/widget again; show the target meanwhile.
        EventWidgetProvider.updateAll(context, target);
        EventTileService.refresh(context);
        return true;
    }

    static void refreshSurfaces(Context context) {
        EventTileService.refresh(context);
        EventWidgetProvider.updateAll(context);
    }
}
