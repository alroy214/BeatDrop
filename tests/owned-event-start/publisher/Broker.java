package com.alroy.eventproof.publisher;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.net.Uri;
import java.util.UUID;

public final class Broker extends Service {
    static final String REQUEST = "com.alroy.eventproof.permission.REQUEST_START";
    static final String CALLER = "com.alroy.eventproof.caller";
    static final String START = "fixture.start";
    static final String TOKEN = "com.alroy.eventproof.TOKEN";
    private static boolean armed;
    private static PendingIntent outstanding;
    private static Uri requestUri;
    static synchronized void arm() {
        if (outstanding != null) outstanding.cancel();
        outstanding = null;
        requestUri = null;
        armed = true; // Process death deliberately revokes authorization.
    }
    static synchronized boolean consume(Uri uri) {
        if (outstanding == null || !requestUri.equals(uri)) return false;
        outstanding = null;
        requestUri = null;
        return true;
    }
    static boolean ready(Context context) {
        var manager = context.getSystemService(NotificationManager.class);
        var channel = manager.getNotificationChannel("event");
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED && manager.areNotificationsEnabled()
                && channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }
    private synchronized PendingIntent issue(int uid) {
        try {
            if (getPackageManager().getPackageUid(CALLER, 0) != uid
                    || getPackageManager().checkSignatures(getApplicationInfo().uid, uid)
                        != PackageManager.SIGNATURE_MATCH) return null;
        } catch (PackageManager.NameNotFoundException denied) { return null; }
        synchronized (Broker.class) {
            if (!armed || Monitor.active || !ready(this)) return null;
            armed = false;
            requestUri = Uri.parse("fixture-event-proof:" + UUID.randomUUID());
            outstanding = PendingIntent.getForegroundService(this, 1,
                    new Intent(this, Monitor.class).setAction(START).setData(requestUri),
                    PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            return outstanding;
        }
    }
    private final IBinder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != IBinder.FIRST_CALL_TRANSACTION)
                return super.onTransact(code, data, reply, flags);
            data.enforceInterface(TOKEN);
            enforceCallingPermission(REQUEST, "Untrusted caller");
            PendingIntent capability = issue(Binder.getCallingUid());
            reply.writeNoException();
            reply.writeTypedObject(capability, 0);
            return true;
        }
    };
    @Override public IBinder onBind(Intent intent) { return binder; }
}
