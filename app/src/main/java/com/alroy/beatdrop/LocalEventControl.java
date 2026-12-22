package com.alroy.beatdrop;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ResultReceiver;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Explicit user actions from a visible BeatDrop screen; no external intent entry point. */
final class LocalEventControl {
    private enum Action { START, RESUME }
    private static final Executor IO = Executors.newSingleThreadExecutor();
    private final AppCompatActivity activity;
    private final EventStore events;
    private final IntConsumer showError;
    private final Consumer<List<LocalMedia.Clip>> onStart;
    private final ActivityResultLauncher<String> notificationPermission;
    private Action pendingGrant;
    private Action grantedOnResume;
    private boolean readingBaseline;
    private int revision;
    private final Handler handler = new Handler(Looper.getMainLooper());

    LocalEventControl(AppCompatActivity activity, IntConsumer showError,
            Consumer<List<LocalMedia.Clip>> onStart) {
        this.activity = activity;
        this.events = new EventStore(activity);
        this.showError = showError;
        this.onStart = onStart;
        notificationPermission = activity.registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    Action action = pendingGrant;
                    pendingGrant = null;
                    if (action == null) return;
                    if (!granted) {
                        if (!activity.isFinishing() && !activity.isDestroyed())
                            showError.accept(R.string.event_notifications_required);
                    } else if (visible()) {
                        begin(action);
                    } else {
                        grantedOnResume = action;
                    }
                });
        activity.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onResume(LifecycleOwner owner) {
                Action action = grantedOnResume;
                grantedOnResume = null;
                if (action != null) begin(action);
            }
        });
    }

    void toggle() {
        if (!visible()) return;
        if (!events.active()) {
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.start_event)
                    .setMessage(R.string.tile_start_confirmation)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.start_event, (dialog, which) -> start())
                    .show();
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.event_active)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.stop_event, (dialog, which) -> stop())
                .show();
    }

    void start() { request(Action.START); }
    void resumeMonitor() { request(Action.RESUME); }

    void stop() {
        revision++;
        pendingGrant = null;
        grantedOnResume = null;
        readingBaseline = false;
        events.stop();
        activity.stopService(new Intent(activity, EventMonitorService.class));
        EventTileService.refresh(activity);
    }

    private boolean visible() {
        return !activity.isFinishing() && !activity.isDestroyed()
                && activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
    }

    private boolean hasFullAccess() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void request(Action action) {
        if (!visible() || pendingGrant != null || readingBaseline
                || (action == Action.START && events.requested())) return;
        if (!hasFullAccess()) { showError.accept(R.string.event_full_permission); return; }
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            pendingGrant = action;
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        begin(action);
    }

    private boolean ready() {
        if (!visible()) return false;
        if (!hasFullAccess()) { showError.accept(R.string.event_full_permission); return false; }
        if (EventMonitorService.notificationsAvailable(activity)) return true;
        showError.accept(R.string.event_notifications_required);
        return false;
    }

    private void begin(Action action) {
        if (readingBaseline || !ready()) return;
        if (action == Action.RESUME) {
            if (events.active()) startMonitor(events.generation(), null);
            return;
        }
        if (events.requested()) return;
        readingBaseline = true;
        int requestRevision = ++revision;
        IO.execute(() -> {
            try {
                List<LocalMedia.Clip> baseline = LocalMedia.read(activity.getContentResolver());
                activity.runOnUiThread(() -> finishStart(requestRevision, baseline));
            } catch (RuntimeException failure) {
                activity.runOnUiThread(() -> {
                    if (requestRevision != revision) return;
                    readingBaseline = false;
                    if (visible()) showError.accept(R.string.library_failed);
                });
            }
        });
    }

    private void finishStart(int requestRevision, List<LocalMedia.Clip> baseline) {
        if (requestRevision != revision) return;
        readingBaseline = false;
        if (!ready() || events.requested()) return;
        List<String> ids = new ArrayList<>();
        for (LocalMedia.Clip clip : baseline) ids.add(clip.id());
        String generation = events.start(ids);
        if (generation == null) return;
        ResultReceiver ack = new ResultReceiver(handler) {
            @Override protected void onReceiveResult(int resultCode, Bundle resultData) {
                if (requestRevision != revision) return;
                if (resultCode == 1 && events.isCurrent(generation) && events.active()) {
                    if (visible()) onStart.accept(baseline);
                } else if (!events.requested() && visible()) {
                    showError.accept(R.string.event_monitor_unavailable);
                }
            }
        };
        if (!startMonitor(generation, ack)) return;
        handler.postDelayed(() -> {
            if (events.isCurrent(generation) && !events.active()) {
                events.stopIfGeneration(generation);
                activity.stopService(new Intent(activity, EventMonitorService.class));
                EventTileService.refresh(activity);
                if (visible()) showError.accept(R.string.event_monitor_unavailable);
            }
        }, 10000);
    }

    private boolean startMonitor(String generation, ResultReceiver ack) {
        if (!events.isCurrent(generation)) return false;
        try {
            Intent intent = new Intent(activity, EventMonitorService.class)
                    .putExtra(EventMonitorService.GENERATION, generation);
            if (ack != null) intent.putExtra(EventMonitorService.ACK, ack);
            activity.startForegroundService(intent);
            return true;
        } catch (RuntimeException failure) {
            if (events.stopIfGeneration(generation)) EventTileService.refresh(activity);
            if (visible()) showError.accept(R.string.event_monitor_unavailable);
            return false;
        }
    }
}
