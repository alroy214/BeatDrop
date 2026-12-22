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
import android.os.ResultReceiver;
import android.net.Uri;
import java.util.Set;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** User-started event observation only; never uploads, assigns or sends anything. */
public final class EventMonitorService extends Service {
    static final String CHANNEL = "active_event";
    static final String REVIEW = "com.alroy.beatdrop.REVIEW_ACTIVE_EVENT";
    static final String GENERATION = "event_generation";
    static final String ACK = "event_foreground_ack";
    private static final int NOTIFICATION = 4101;
    private static final String STOP = "com.alroy.beatdrop.STOP_EVENT";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private EventStore events;
    private String monitorGeneration;
    private boolean observing;
    private boolean closed;
    private int lastCount = -1;
    private CameraSingleVideo.Candidate lastTemporaryCandidate;
    private long lastCandidateAt;
    private Runnable singleTimeout;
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
        String generation = intent == null ? null : intent.getStringExtra(GENERATION);
        if (intent != null && CameraEventBroker.START_ACTION.equals(intent.getAction())) {
            CameraEventBroker.Request command = CameraEventBroker.redeem(this,
                    intent.getStringExtra(CameraEventBroker.TOKEN));
            if (command == null) {
                if (!events.requested()) stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (command.mode() == CameraEventBroker.Mode.STOP) {
                String stopped = command.generation();
                if (CameraEventBroker.isCameraGeneration(stopped) && events.stopIfGeneration(stopped)) {
                    CameraEventBroker.completed(stopped, "stopped");
                    EventTileService.refresh(this);
                    stopSelf();
                } else if (!events.requested()) stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (events.requested()) return START_NOT_STICKY;
            generation = events.start(command.baseline());
            if (generation == null) {
                if (!events.requested()) stopSelf(startId);
                return START_NOT_STICKY;
            }
            CameraEventBroker.started(this, generation, command);
        }
        if (intent != null && STOP.equals(intent.getAction())) {
            if (events.stopIfGeneration(generation)) {
                CameraEventBroker.completed(generation, "stopped");
                EventTileService.refresh(this);
                stopSelf();
            } else if (!events.requested()) stopSelf(startId);
            return START_NOT_STICKY;
        }
        ResultReceiver ack = intent == null ? null : intent.getParcelableExtra(ACK);
        if (!events.isCurrent(generation)) {
            if (ack != null) ack.send(0, null);
            if (!events.requested()) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (!generation.equals(monitorGeneration)) {
            lastCount = -1;
            lastTemporaryCandidate = null;
            lastCandidateAt = 0;
            if (singleTimeout != null) handler.removeCallbacks(singleTimeout);
            singleTimeout = null;
        }
        monitorGeneration = generation;
        try {
            if (!hasFullAccess() || !notificationsAvailable(this)
                    || !CameraEventBroker.cameraSessionAllowed(this, generation)) throw new IllegalStateException();
            startForeground(NOTIFICATION, notification(-1, generation));
            if (!observing) {
                getContentResolver().registerContentObserver(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
                observing = true;
            }
            if (!CameraEventBroker.activateSingle(this, generation)) throw new IllegalStateException();
            if (!events.acknowledge(generation)) throw new IllegalStateException();
            if (CameraEventBroker.temporary(generation) != null && singleTimeout == null) {
                String owner = generation;
                singleTimeout = () -> finishTemporary(owner, "expired");
                handler.postDelayed(singleTimeout, 600_000L);
            }
            EventTileService.refresh(this);
            handler.removeCallbacks(refresh);
            handler.post(refresh);
            if (ack != null) ack.send(1, null);
        } catch (RuntimeException e) {
            stopUnexpectedly(generation);
            if (ack != null) ack.send(0, null);
        }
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

    private void stopUnexpectedly(String generation) {
        if (events.stopIfGeneration(generation)) {
            CameraEventBroker.completed(generation, "unavailable");
            EventTileService.refresh(this);
            stopSelf();
        } else if (!events.requested()) stopSelf();
    }

    private boolean hasFullAccess() {
        return checkSelfPermission(Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    private void scan() {
        String generation = monitorGeneration;
        if (closed || !events.isCurrent(generation) || !events.active()) {
            if (!events.requested()) stopSelf();
            return;
        }
        if (!hasFullAccess() || !notificationsAvailable(this)
                || !CameraEventBroker.cameraSessionAllowed(this, generation)) { stopUnexpectedly(generation); return; }
        CameraSingleVideo single = CameraEventBroker.temporary(generation);
        if (single != null) {
            scanTemporary(generation, single);
            return;
        }
        Set<String> baseline = events.baseline();
        worker.execute(() -> {
            try {
                List<String> ids = new ArrayList<>();
                for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver())) ids.add(clip.id());
                int count = EventSession.newVideos(baseline, ids).size();
                handler.post(() -> {
                    if (closed || !events.isCurrent(generation) || !events.active()) return;
                    if (!hasFullAccess() || !notificationsAvailable(this)
                            || !CameraEventBroker.cameraSessionAllowed(this, generation)) {
                        stopUnexpectedly(generation); return;
                    }
                    if (count != lastCount) {
                        lastCount = count;
                        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(count, generation));
                    }
                    if (CameraEventBroker.isCameraGeneration(generation)) {
                        handler.removeCallbacks(refresh);
                        handler.postDelayed(refresh, 5000L);
                    }
                });
            } catch (RuntimeException e) { handler.post(() -> { if (!closed) stopUnexpectedly(generation); }); }
        });
    }
    private void scanTemporary(String generation, CameraSingleVideo single) {
        worker.execute(() -> {
            CameraSingleVideo.Result result;
            try { result = single.find(this); }
            catch (RuntimeException failure) { result = new CameraSingleVideo.Result(true, null); }
            CameraSingleVideo.Result checked = result;
            handler.post(() -> {
                if (closed || !events.active() || !events.isCurrent(generation)
                        || CameraEventBroker.temporary(generation) != single) return;
                if (!CameraEventBroker.cameraSessionAllowed(this, generation) || checked.unavailable()) {
                    finishTemporary(generation, "unavailable");
                    return;
                }
                CameraSingleVideo.Candidate candidate = checked.candidate();
                long now = android.os.SystemClock.elapsedRealtime();
                if (candidate == null) {
                    lastTemporaryCandidate = null;
                    lastCandidateAt = 0;
                } else if (candidate.equals(lastTemporaryCandidate) && now - lastCandidateAt >= 500) {
                    // Two separate reads of the same unique finalized row, never an arbitrary latest clip.
                    if (new MarkStore(this).markConfirmed(candidate.uri()))
                        finishTemporary(generation, "tagged");
                    else finishTemporary(generation, "unavailable");
                    return;
                } else if (!candidate.equals(lastTemporaryCandidate)) {
                    lastTemporaryCandidate = candidate;
                    lastCandidateAt = now;
                }
                handler.removeCallbacks(refresh);
                handler.postDelayed(refresh, 800);
            });
        });
    }

    private void finishTemporary(String generation, String outcome) {
        if (CameraEventBroker.temporary(generation) == null || !events.isCurrent(generation)) return;
        if (events.stopIfGeneration(generation)) {
            CameraEventBroker.completed(generation, outcome);
            EventTileService.refresh(this);
            stopSelf();
        }
    }

    private Notification notification(int count, String generation) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).setAction(REVIEW)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, EventMonitorService.class).setAction(STOP)
                        .setData(Uri.parse("beatdrop:event-stop/" + generation))
                        .putExtra(GENERATION, generation), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_beatdrop)
                .setContentTitle(getString(CameraEventBroker.isSingle(generation)
                        ? R.string.camera_event_single : R.string.event_active))
                .setContentText(count < 0 ? getString(CameraEventBroker.isSingle(generation)
                        ? R.string.camera_event_waiting_video : R.string.event_monitoring)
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
        if (events.stopIfGeneration(monitorGeneration)) {
            CameraEventBroker.completed(monitorGeneration, "unavailable");
            EventTileService.refresh(this);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
