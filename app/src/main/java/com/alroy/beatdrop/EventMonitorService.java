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
import android.os.SystemClock;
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
    private Integer pendingCapabilityStart;
    private EventMode pendingTarget = EventMode.PERSISTENT;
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
        if (intent != null && EventStartCapability.ACTION.equals(intent.getAction())) {
            startByCapability(intent);
            return START_NOT_STICKY;
        }
        if (!events.active()) {
            if (pendingCapabilityStart == null) stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startMonitoring();
        } catch (RuntimeException e) { stopSelf(); }
        return START_NOT_STICKY;
    }
    private void startMonitoring() {
        startForeground(NOTIFICATION, notification(-1));
        if (!observing) {
            getContentResolver().registerContentObserver(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
            observing = true;
        }
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    private void startByCapability(Intent intent) {
        if (pendingCapabilityStart != null) return;
        Integer claim = EventStartCapability.claim(intent);
        if (claim == null) {
            if (!events.active()) stopSelf();
            return;
        }
        EventMode target = EventStartCapability.targetMode(intent);
        if (events.active()) {
            // Long press during one-video mode upgrades in place; the
            // baseline (and the filming) is untouched.
            EventStartCapability.TICKETS.abandon(claim);
            events.setMode(target);
            try {
                startMonitoring();
                EventTileService.refresh(this);
            } catch (RuntimeException rejected) { stopSelf(); }
            return;
        }
        pendingTarget = target;
        pendingCapabilityStart = claim;
        try {
            // Meet Android's foreground-service deadline while reading the same local
            // baseline as MainActivity, but do not persist an active event yet.
            startForeground(NOTIFICATION, pendingStartNotification());
            worker.execute(() -> {
                List<String> ids = new ArrayList<>();
                try {
                    // Finished videos only: a clip still recording must
                    // count when it ends, not hide inside the baseline.
                    for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver()))
                        if (clip.durationMillis() > 0) ids.add(clip.id());
                } catch (RuntimeException unreadable) {
                    // No prerequisite gate: start anyway with an empty
                    // baseline and observe once access exists.
                }
                handler.post(() -> finishCapabilityStart(claim, ids));
            });
        } catch (RuntimeException rejected) {
            EventStartCapability.TICKETS.abandon(claim);
            pendingCapabilityStart = null;
            stopSelf();
        }
    }

    private void finishCapabilityStart(int claim, List<String> ids) {
        pendingCapabilityStart = null;
        if (closed || events.active()) { EventStartCapability.TICKETS.abandon(claim); return; }
        if (ids == null || !EventStartCapability.TICKETS.current(claim, SystemClock.elapsedRealtime())) {
            EventStartCapability.TICKETS.abandon(claim);
            stopSelf();
            return;
        }
        events.start(ids, pendingTarget);
        try {
            startMonitoring();
            EventTileService.refresh(this);
        } catch (RuntimeException rejected) {
            events.stop();
            stopSelf();
        }
    }

    private PendingIntent stopIntent() {
        return PendingIntent.getService(this, 1,
                new Intent(this, EventMonitorService.class).setAction(STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification pendingStartNotification() {
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_beatdrop)
                .setContentTitle(getString(R.string.start_event))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop_event),
                        stopIntent()).build())
                .build();
    }

    private boolean hasFullAccess() {
        return checkSelfPermission(Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    private void scan() {
        if (closed || !events.active()) { stopSelf(); return; }
        if (!hasFullAccess()) {
            // Started without prerequisites; stay up and recheck until
            // media access exists instead of dying on the user.
            handler.removeCallbacks(refresh);
            handler.postDelayed(refresh, 30_000);
            return;
        }
        worker.execute(() -> {
            try {
                List<String> ids = new ArrayList<>();
                List<String> finished = new ArrayList<>();
                for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver())) {
                    ids.add(clip.id());
                    if (clip.durationMillis() > 0) finished.add(clip.id());
                }
                int count = EventSession.newVideos(events.baseline(), ids).size();
                boolean nextVideoEnded = !EventSession.newVideos(events.baseline(), finished).isEmpty();
                handler.post(() -> {
                    if (closed) return;
                    if (!events.active()) { stopSelf(); return; }
                    if (events.mode().endsAfterNextVideo() && nextVideoEnded) {
                        // One-video mode: the next video ended, event is over.
                        events.stop();
                        EventTileService.refresh(this);
                        stopSelf();
                        return;
                    }
                    if (count != lastCount) {
                        lastCount = count;
                        // Foreground notification is required; runtime denial can hide it from the drawer.
                        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                == PackageManager.PERMISSION_GRANTED)
                            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(count));
                    }
                });
            } catch (RuntimeException e) {
                handler.post(() -> {
                    if (closed || !events.active()) return;
                    handler.removeCallbacks(refresh);
                    handler.postDelayed(refresh, 30_000);
                });
            }
        });
    }
    private Notification notification(int count) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).setAction(REVIEW)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = stopIntent();
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_beatdrop)
                .setContentTitle(getString(events.mode() == EventMode.ONE
                        ? R.string.event_one_video : R.string.event_active))
                .setContentText(count < 0 ? getString(R.string.event_monitoring)
                        : getString(R.string.event_notification_count, count))
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, getString(R.string.stop_event), stop).build())
                .build();
    }
    @Override public void onDestroy() {
        closed = true;
        if (pendingCapabilityStart != null) EventStartCapability.TICKETS.abandon(pendingCapabilityStart);
        handler.removeCallbacksAndMessages(null);
        if (observing) getContentResolver().unregisterContentObserver(observer);
        worker.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
