package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Home-screen widget for the normal tier: shows the current mode and
 * prepares the event service (one video / persistent / stop) without
 * opening the app. Updated whenever the mode changes — service start,
 * stop, one-video auto-end, tile, camera button and in-app controls all
 * call {@link #updateAll}.
 */
public final class EventWidgetProvider extends AppWidgetProvider {
    static final String ACTION_ONE = "com.alroy.beatdrop.WIDGET_ONE_VIDEO";
    static final String ACTION_PERSISTENT = "com.alroy.beatdrop.WIDGET_PERSISTENT";
    static final String ACTION_STOP = "com.alroy.beatdrop.WIDGET_STOP";

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        EventMode mode = new EventStore(context).mode();
        for (int id : ids) manager.updateAppWidget(id, views(context, mode));
    }

    @Override public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent == null ? null : intent.getAction();
        EventMode target = ACTION_ONE.equals(action) ? EventMode.ONE
                : ACTION_PERSISTENT.equals(action) ? EventMode.PERSISTENT
                : ACTION_STOP.equals(action) ? EventMode.OFF : null;
        if (target == null) return;
        if (!EventControl.apply(context, target)) {
            // Start could not be issued from the widget; open the Event
            // screen so the owner can start there instead of failing silently.
            Intent open = new Intent(context, MainActivity.class)
                    .setAction(EventTileService.OPEN_EVENT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(open);
            updateAll(context);
        }
    }

    static void updateAll(Context context) {
        updateAll(context, new EventStore(context).mode());
    }

    static void updateAll(Context context, EventMode mode) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(
                new ComponentName(context, EventWidgetProvider.class));
        for (int id : ids) manager.updateAppWidget(id, views(context, mode));
    }

    private static RemoteViews views(Context context, EventMode mode) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.event_widget);
        views.setTextViewText(R.id.widget_title, context.getString(R.string.event_tile));
        views.setTextViewText(R.id.widget_state, context.getString(switch (mode) {
            case OFF -> R.string.widget_state_off;
            case ONE -> R.string.widget_state_one;
            case PERSISTENT -> R.string.widget_state_persistent;
        }));
        views.setTextViewText(R.id.widget_one, context.getString(R.string.widget_one_video));
        views.setTextViewText(R.id.widget_persistent,
                context.getString(R.string.widget_persistent));
        views.setTextViewText(R.id.widget_stop, context.getString(R.string.stop_event));
        views.setOnClickPendingIntent(R.id.widget_one, action(context, ACTION_ONE, 51));
        views.setOnClickPendingIntent(R.id.widget_persistent,
                action(context, ACTION_PERSISTENT, 52));
        views.setOnClickPendingIntent(R.id.widget_stop, action(context, ACTION_STOP, 53));
        Intent open = new Intent(context, MainActivity.class)
                .setAction(EventTileService.OPEN_EVENT)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        views.setOnClickPendingIntent(R.id.widget_state, PendingIntent.getActivity(
                context, 54, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return views;
    }

    private static PendingIntent action(Context context, String action, int request) {
        Intent intent = new Intent(context, EventWidgetProvider.class).setAction(action);
        return PendingIntent.getBroadcast(context, request, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
