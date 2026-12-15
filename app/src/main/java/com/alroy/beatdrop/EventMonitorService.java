package com.alroy.beatdrop;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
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
    private static final int NOTIFICATION = 4101;
    static final String VIDEO_CHANNEL = "new_event_video";
    private static final int VIDEO_NOTIFICATION = 4102;
    private boolean scanning;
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
        NotificationChannel videoChannel = new NotificationChannel(VIDEO_CHANNEL,
                getString(R.string.new_video_channel), NotificationManager.IMPORTANCE_HIGH);
        videoChannel.setDescription(getString(R.string.new_video_channel_description));
        manager.createNotificationChannel(videoChannel);
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            events.stop(); EventTileService.refresh(this); stopSelf(); return START_NOT_STICKY;
        }
        if (!events.active() || !hasFullAccess()) {
            stopSelf(); return START_NOT_STICKY;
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
        } catch (RuntimeException e) { stopSelf(); }
        return START_NOT_STICKY;
    }
    private boolean hasFullAccess() {
        return checkSelfPermission(Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    private void scan() {
        if (closed || !events.active() || !hasFullAccess()) { stopSelf(); return; }
        if (scanning) { handler.postDelayed(refresh,1200); return; }
        scanning = true;
        worker.execute(() -> {
            try {
                List<LocalMedia.Clip> clips = LocalMedia.read(getContentResolver());
                List<String> ids = new ArrayList<>();
                for (LocalMedia.Clip clip : clips) ids.add(clip.id());
                List<String> added = EventSession.newVideos(events.baseline(), ids);
                int count = added.size();
                List<LocalMedia.Clip> ready = new ArrayList<>();
                for (LocalMedia.Clip clip : clips) if (added.contains(clip.id()) && clip.durationMillis()>0
                        && !events.notified().contains(clip.id())) {
                    try {
                        LocalMedia.verifyReadable(getContentResolver(),List.of(clip.id()));
                        ready.add(clip);
                    } catch (java.io.IOException | SecurityException ignored) { /* Retry on next scan. */ }
                }
                handler.post(() -> {
                    scanning = false;
                    if (closed) return;
                    if (!events.active() || !hasFullAccess()) { stopSelf(); return; }
                    if (canNotify()) {
                        for (LocalMedia.Clip clip : ready) if (!events.notified().contains(clip.id()))
                            notifyVideo(clip);
                    }
                    handler.removeCallbacks(refresh);
                    handler.postDelayed(refresh,5000);
                    if (count != lastCount) {
                        lastCount = count;
                        // Foreground notification is required; runtime denial can hide it from the drawer.
                        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                == PackageManager.PERMISSION_GRANTED)
                            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(count));
                    }
                });
            } catch (RuntimeException e) { handler.post(() -> { if (!closed) stopSelf(); }); }
        });
    }
    private boolean canNotify() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        return manager.areNotificationsEnabled()
                && (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED)
                && manager.getNotificationChannel(VIDEO_CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    private void notifyVideo(LocalMedia.Clip clip) {
        // Each canonical URI has its own PendingIntent identity and notification tag.
        Intent intent = new Intent(this,MainActivity.class).setAction(MainActivity.OPEN_VIDEO)
                .setData(android.net.Uri.parse(clip.id()))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(this,0,intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this,VIDEO_CHANNEL)
                .setSmallIcon(R.drawable.ic_beatdrop)
                .setContentTitle(getString(R.string.new_video_title))
                .setContentText(clip.name()==null ? getString(R.string.unnamed_video) : clip.name())
                .setStyle(new Notification.BigTextStyle().bigText(getString(R.string.new_video_text)))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null,getString(R.string.video_details),open).build())
                .build();
        if (events.markNotified(clip.id()))
            getSystemService(NotificationManager.class).notify(clip.id(),VIDEO_NOTIFICATION,n);
    }
    private Notification notification(int count) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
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
