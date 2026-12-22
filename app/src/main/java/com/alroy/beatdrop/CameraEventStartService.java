package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * The one broker transport. Package visibility hides BeatDrop's content
 * provider from the camera apps and broadcast sender identity is not
 * exposed, but an explicit bind reaches this service and the Binder
 * calling UID identifies the camera. Only a trusted camera (sole UID
 * owner, platform-installed Pixel Camera or Google-signed Camera Go,
 * module loaded, device unlocked) receives the one-use start command;
 * the visible camera window sends it. No media or session data.
 */
public final class CameraEventStartService extends Service {
    static final int TRANSACTION_ISSUE_START = IBinder.FIRST_CALL_TRANSACTION;

    private final IBinder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != TRANSACTION_ISSUE_START) return super.onTransact(code, data, reply, flags);
            int uid = Binder.getCallingUid();
            String[] packages = getPackageManager().getPackagesForUid(uid);
            String caller = packages != null && packages.length == 1 ? packages[0] : null;
            Log.i("BeatDropCamera", "BROKER_BIND caller=" + caller + " uid=" + uid);
            PendingIntent start = null;
            if (CameraBroker.trustedCaller(
                    CameraEventStartService.this, caller, uid)
                    && CameraBroker.unlocked(CameraEventStartService.this)) {
                start = EventStartCapability.issueForLocalStartRequest(
                        CameraEventStartService.this);
            }
            Log.i("BeatDropCamera", start == null ? "BROKER_REJECTED" : "BROKER_ISSUED");
            if (reply != null) {
                reply.writeNoException();
                reply.writeParcelable(start, 0);
            }
            return true;
        }
    };

    @Override public IBinder onBind(Intent intent) { return binder; }
}
