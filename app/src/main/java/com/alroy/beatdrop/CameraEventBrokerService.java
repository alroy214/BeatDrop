package com.alroy.beatdrop;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * Bound-service fallback for the camera button, used only when the
 * provider call never reaches BeatDrop (no URI grant in force, so
 * package visibility hides the provider). An explicit bind is also a
 * plain Binder transport: no activity is launched, so the camera is
 * never paused and filming is never reset. The Binder calling UID
 * identifies the camera and the same trust check as the provider
 * decides; only a trusted camera (sole UID owner, platform-installed
 * Pixel Camera or Google-signed Camera Go, module loaded, device
 * unlocked) drives the event. The reply carries the resulting mode
 * and, for a start, the one-use start command the visible camera
 * window sends. No media or session data crosses the binder.
 */
public final class CameraEventBrokerService extends Service {
    static final int TRANSACTION_GESTURE = IBinder.FIRST_CALL_TRANSACTION;

    private final IBinder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply,
                int flags) throws RemoteException {
            if (code != TRANSACTION_GESTURE)
                return super.onTransact(code, data, reply, flags);
            int uid = Binder.getCallingUid();
            String[] packages = getPackageManager().getPackagesForUid(uid);
            String caller = packages != null && packages.length == 1 ? packages[0] : null;
            EventMode.Gesture gesture = data != null
                    && "LONG_PRESS".equals(data.readString())
                    ? EventMode.Gesture.LONG_PRESS : EventMode.Gesture.TAP;
            Log.i("BeatDropCamera", "BIND_CALL caller=" + caller + " uid=" + uid
                    + " gesture=" + gesture);
            CameraBroker.Result result = CameraBroker.applyGesture(
                    CameraEventBrokerService.this, caller, uid, gesture);
            Log.i("BeatDropCamera", result.applied
                    ? "BIND_ISSUED mode=" + result.mode : "BIND_REJECTED");
            if (reply != null) {
                reply.writeNoException();
                reply.writeString(result.mode.name());
                reply.writeInt(result.applied ? 1 : 0);
                reply.writeParcelable(result.start, 0);
            }
            return true;
        }
    };

    @Override public IBinder onBind(Intent intent) { return binder; }
}
