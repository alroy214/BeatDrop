package com.alroy.beatdrop;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/** Scope one watcher to the foreground activity. Resume, pause and preference callbacks run on main. */
final class ForegroundUpdateOffer {
    static final String CHANNEL = "system_updates";
    private static final String ENABLED = "enabled";
    private static final String OFFERED = "offered_preview_run";
    private static final int NOTIFICATION_ID = 271150;
    private final Activity activity;
    private final SharedPreferences preferences;
    private final ConnectivityManager connectivity;
    private final NotificationManager notifications;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PendingIntent openUpdater;
    private final CharSequence title;
    private final CharSequence update;
    private volatile int generation;
    private volatile boolean foreground;
    private boolean validated;
    private boolean checking;
    private boolean pending;
    private boolean registered;
    private final Runnable networkChanged = this::observe;
    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        @Override public void onLost(Network network) { scheduleObservation(); }
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            scheduleObservation();
        }
    };

    ForegroundUpdateOffer(Activity activity, PendingIntent openUpdater, CharSequence channelName,
                          CharSequence title, CharSequence update) {
        this.activity = activity;
        this.openUpdater = openUpdater;
        this.title = title;
        this.update = update;
        preferences = activity.getSharedPreferences("foreground_update_offer", Context.MODE_PRIVATE);
        connectivity = activity.getSystemService(ConnectivityManager.class);
        notifications = activity.getSystemService(NotificationManager.class);
        if (notifications != null && Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(new NotificationChannel(
                    CHANNEL, channelName, NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    boolean enabled() { return preferences.getBoolean(ENABLED, false); }

    void setEnabled(boolean enabled) {
        preferences.edit().putBoolean(ENABLED, enabled).apply();
        generation++;
        validated = false;
        pending = false;
        if (!enabled && notifications != null) notifications.cancel(NOTIFICATION_ID);
        observe();
    }

    void resume() {
        if (foreground) return;
        foreground = true;
        if (connectivity != null) {
            try {
                connectivity.registerDefaultNetworkCallback(callback);
                registered = true;
            } catch (RuntimeException unavailable) {
                // Fail closed if the platform cannot provide network state.
                registered = false;
            }
        }
        observe();
    }

    void pause() {
        foreground = false;
        generation++;
        validated = false;
        pending = false;
        main.removeCallbacks(networkChanged);
        if (registered) {
            connectivity.unregisterNetworkCallback(callback);
            registered = false;
        }
    }

    private void scheduleObservation() {
        main.removeCallbacks(networkChanged);
        main.postDelayed(networkChanged, 350);
    }

    private boolean hasValidatedNetwork() {
        if (connectivity == null) return false;
        try {
            Network network = connectivity.getActiveNetwork();
            NetworkCapabilities caps = network == null ? null : connectivity.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (SecurityException denied) {
            return false;
        }
    }

    private boolean canNotify() {
        if (notifications == null || !notifications.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return false;
        if (Build.VERSION.SDK_INT < 26) return true;
        NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
        return channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private boolean eligible(int snapshot) {
        if (snapshot != generation || openUpdater == null || !foreground || !enabled()) return false;
        return canNotify() && hasValidatedNetwork();
    }

    private void observe() {
        boolean available = registered && eligible(generation);
        if (available == validated) return;
        validated = available;
        generation++;
        pending = available;
        startPending();
    }

    private void startPending() {
        if (checking || !pending || !eligible(generation)) return;
        pending = false;
        checking = true;
        int snapshot = generation;
        new Thread(() -> {
            try {
                Integer run = PreviewUpdates.discoverAutomaticOffer(activity, () -> eligible(snapshot));
                main.post(() -> finish(snapshot, run));
            } catch (RuntimeException rejected) {
                main.post(() -> finish(snapshot, null));
            }
        }, "beatdrop-preview-offer").start();
    }

    private void finish(int snapshot, Integer run) {
        checking = false;
        if (run != null && eligible(snapshot) && run > preferences.getInt(OFFERED, 0)) {
            try {
                Notification.Builder notification = Build.VERSION.SDK_INT >= 26
                        ? new Notification.Builder(activity, CHANNEL) : new Notification.Builder(activity);
                notification.setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(title).setContentText(update).setContentIntent(openUpdater)
                        .addAction(new Notification.Action.Builder(null, update, openUpdater).build())
                        .setAutoCancel(true).setOnlyAlertOnce(true);
                notifications.notify(NOTIFICATION_ID, notification.build());
                preferences.edit().putInt(OFFERED, run).apply();
            } catch (SecurityException revoked) {
                // User revoked posting between eligibility and notify; do not mark the offer shown.
            }
        }
        startPending();
    }
}
