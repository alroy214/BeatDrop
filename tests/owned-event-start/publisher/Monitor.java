package com.alroy.eventproof.publisher;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

public final class Monitor extends Service {
    static volatile boolean active; // Only the main thread creates/stops sessions.
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if ("fixture.stop".equals(action)) {
            active = false;
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY;
        }
        if (active) return START_NOT_STICKY;
        if (!Broker.START.equals(action) || !Broker.consume(intent.getData()) || !Broker.ready(this)) {
            stopSelf(); return START_NOT_STICKY;
        }
        var stop = PendingIntent.getService(this, 2, new Intent(this, Monitor.class)
                .setAction("fixture.stop"), PendingIntent.FLAG_IMMUTABLE);
        try {
            startForeground(1, new Notification.Builder(this, "event")
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle("Synthetic event active")
                    .setOngoing(true)
                    .addAction(new Notification.Action.Builder(null, "Stop event", stop).build())
                    .build());
            active = true; // Never mark a session active before successful foreground promotion.
        } catch (SecurityException | IllegalStateException rejected) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy() { active = false; super.onDestroy(); }
}
