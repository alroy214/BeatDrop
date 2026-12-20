package com.alroy.beatdrop;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/** App-owned prerequisites for local event monitoring, not a provider capability probe. */
final class EventPermissions {
    private EventPermissions() {}

    static boolean hasFullVideoAccess(Context context) {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean hasNotificationsAvailable(Context context) {
        return hasNotificationPermission(context)
                && androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    static boolean hasEventNotificationsAvailable(Context context) {
        if (!hasNotificationsAvailable(context)) return false;
        android.app.NotificationManager manager = context.getSystemService(android.app.NotificationManager.class);
        if (manager == null) return false;
        android.app.NotificationChannel channel = manager.getNotificationChannel(EventMonitorService.CHANNEL);
        return channel == null || channel.getImportance() != android.app.NotificationManager.IMPORTANCE_NONE;
    }

    static boolean hasNotificationPermission(Context context) {
        return Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }
}
