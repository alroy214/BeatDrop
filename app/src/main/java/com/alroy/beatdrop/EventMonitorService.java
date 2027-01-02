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
    static final String OPEN_CLIP = "com.alroy.beatdrop.OPEN_CLIP";
    static final String CLIP_ID = "clipId";
    static final String CLIP_NAME = "clipName";
    private static final String READY_CHANNEL = "video_ready";
    private static final int NOTIFICATION = 4101;
    private static final String STOP = "com.alroy.beatdrop.STOP_EVENT";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private EventStore events;
    private boolean observing;
    private Integer pendingCapabilityStart;
    private EventMode pendingTarget = EventMode.PERSISTENT;
    private boolean closed;
    private boolean foregroundStarted;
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
        NotificationChannel ready = new NotificationChannel(READY_CHANNEL,
                getString(R.string.video_ready_channel), NotificationManager.IMPORTANCE_DEFAULT);
        ready.setDescription(getString(R.string.video_ready_channel_description));
        manager.createNotificationChannel(ready);
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            events.stop(); EventControl.refreshSurfaces(this); stopSelf(); return START_NOT_STICKY;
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
        // Repeated startForeground/notification posts on a second tap are
        // a window/status disturbance over the camera; post once only.
        if (!foregroundStarted) {
            startForeground(NOTIFICATION, notification(-1));
            foregroundStarted = true;
        }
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
                EventControl.refreshSurfaces(this);
            } catch (RuntimeException rejected) { stopSelf(); }
            return;
        }
        pendingTarget = target;
        pendingCapabilityStart = claim;
        try {
            // Meet Android's foreground-service deadline while reading the same local
            // baseline as MainActivity, but do not persist an active event yet.
            if (!foregroundStarted) {
                startForeground(NOTIFICATION, pendingStartNotification());
                foregroundStarted = true;
            }
            worker.execute(() -> {
                List<String> ids = new ArrayList<>();
                try {
                    // Finished videos only: a clip still recording must
                    // count when it ends, not hide inside the baseline.
                    long now = System.currentTimeMillis();
                    for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver()))
                        if (clip.durationMillis() > 0
                                || clip.recordedMillis() < now - 3L*60*60*1000)
                            ids.add(clip.id());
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
            EventControl.refreshSurfaces(this);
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
                List<LocalMedia.Clip> finished = new ArrayList<>();
                for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver())) {
                    ids.add(clip.id());
                    if (clip.durationMillis() > 0) finished.add(clip);
                }
                int count = EventSession.newVideos(events.baseline(), ids).size();
                List<String> finishedIds = new ArrayList<>();
                for (LocalMedia.Clip clip : finished) finishedIds.add(clip.id());
                java.util.Set<String> newFinished =
                        new java.util.HashSet<>(EventSession.newVideos(events.baseline(), finishedIds));
                List<LocalMedia.Clip> readyClips = new ArrayList<>();
                for (LocalMedia.Clip clip : finished)
                    if (newFinished.contains(clip.id())) readyClips.add(clip);
                handler.post(() -> {
                    if (closed) return;
                    if (!events.active()) { stopSelf(); return; }
                    notifyFinished(readyClips);
                    if (events.mode().endsAfterNextVideo() && !readyClips.isEmpty()) {
                        // One-video mode: that video ended, event is over. Its
                        // dedicated notification above stays for recipient capture.
                        events.stop();
                        EventControl.refreshSurfaces(this);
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

    /** One notification per finished video, opening recipient capture for that clip. */
    private void notifyFinished(List<LocalMedia.Clip> clips) {
        // Mode-marked registry first: Home needs-recipients must know these
        // videos even when notifications are not permitted.
        List<String> ids = new ArrayList<>();
        for (LocalMedia.Clip clip : clips) ids.add(clip.id());
        if (!ids.isEmpty()) events.markCaptured(ids);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        // Notifications switch off means no ready notification shown.
        if (!new SetupState(this).notificationsEnabled()) return;
        java.util.Set<String> already = events.notified();
        List<String> fresh = new ArrayList<>();
        PhotosLinkStore links = new PhotosLinkStore(this);
        for (LocalMedia.Clip clip : clips) {
            if (already.contains(clip.id())) continue;
            fresh.add(clip.id());
            int notificationId = 5000 + (clip.id().hashCode() & 0x7fffffff) % 100000;
            Intent open = new Intent(this, MainActivity.class).setAction(OPEN_CLIP)
                    .setData(android.net.Uri.parse(clip.id()))
                    .putExtra(CLIP_ID, clip.id()).putExtra(CLIP_NAME, clip.name())
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pending = PendingIntent.getActivity(this, notificationId, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            boolean linkReady = !links.get(clip.id()).isEmpty();
            if (linkReady) worker.execute(() -> ManagedQrSync.publishReservedLinksForVideo(this, clip.id(), links.get(clip.id())));
            Notification notification = new Notification.Builder(this, READY_CHANNEL)
                    .setSmallIcon(R.drawable.ic_beatdrop)
                    .setContentTitle(getString(R.string.video_ready_title))
                    .setContentText(getString(linkReady ? R.string.video_ready_link
                            : TierDetector.linkSource(this) == CapabilityTier.LinkSource.PHOTOS
                                    ? R.string.video_ready_pending
                                    : R.string.video_ready_pending_drive))
                    .setContentIntent(pending).setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .build();
            getSystemService(NotificationManager.class).notify(notificationId, notification);
        }
        if (!fresh.isEmpty()) events.markNotified(fresh);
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
        foregroundStarted = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        EventControl.refreshSurfaces(this);
        super.onDestroy();
    }
}
