package com.alroy.beatdrop;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** User-started event observation only; never uploads, assigns or sends anything. */
public final class EventMonitorService extends Service {
    static final String CHANNEL = "active_event";
    static final String REVIEW = "com.alroy.beatdrop.REVIEW_ACTIVE_EVENT";
    private static final int NOTIFICATION = 4101;
    private static final String STOP = "com.alroy.beatdrop.STOP_EVENT";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private EventStore events;
    private boolean observing;
    private boolean closed;
    private int lastCount = -1;
    private final Runnable refresh = this::scan;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) {
            handler.removeCallbacks(refresh);
            handler.postDelayed(refresh, 1200);
        }
    };
    @Override public void onCreate() {
        super.onCreate();
        events = new EventStore(this);
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                getString(R.string.event_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.event_channel_description));
        manager.createNotificationChannel(channel);
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            events.stop(); EventTileService.refresh(this); stopSelf(); return START_NOT_STICKY;
        }
        if (!events.active()) { stopSelf(); return START_NOT_STICKY; }
        if (!hasFullAccess() || !notificationsAvailable(this)) {
            stopUnexpectedly(); return START_NOT_STICKY;
        }
        try {
            startForeground(NOTIFICATION, notification(-1));
            if (!observing) {
                getContentResolver().registerContentObserver(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
                observing = true;
            }
            handler.removeCallbacks(refresh);
            handler.post(refresh);
        } catch (RuntimeException e) { stopUnexpectedly(); }
        return START_NOT_STICKY;
    }

    static boolean notificationsAvailable(Context context) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return false;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private void stopUnexpectedly() {
        if (events.active()) {
            events.stop();
            EventTileService.refresh(this);
        }
        stopSelf();
    }

    private boolean hasFullAccess() {
        return checkSelfPermission(Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    private void scan() {
        if (closed || !events.active()) { stopSelf(); return; }
        if (!hasFullAccess() || !notificationsAvailable(this)) { stopUnexpectedly(); return; }
        worker.execute(() -> {
            try {
                List<String> ids = new ArrayList<>();
                for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver())) ids.add(clip.id());
                int count = EventSession.newVideos(events.baseline(), ids).size();
                handler.post(() -> {
                    if (closed) return;
                    if (!events.active()) { stopSelf(); return; }
                    if (!hasFullAccess() || !notificationsAvailable(this)) { stopUnexpectedly(); return; }
                    if (count != lastCount) {
                        lastCount = count;
                        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(count));
                    }
                });
            } catch (RuntimeException e) { handler.post(() -> { if (!closed) stopUnexpectedly(); }); }
        });
    }
    private Notification notification(int count) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).setAction(REVIEW)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, EventMonitorService.class).setAction(STOP), flags);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_beatdrop)
                .setContentTitle(getString(R.string.event_active))
                .setContentText(count < 0 ? getString(R.string.event_monitoring)
                        : getString(R.string.event_notification_count, count))
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop_event), stop).build())
                .build();
    }
    @Override public void onDestroy() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        if (observing) getContentResolver().unregisterContentObserver(observer);
        worker.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
