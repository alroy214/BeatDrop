package com.alroy.beatdrop;

import android.app.Activity;
import android.app.PendingIntent;
import android.os.Bundle;
import android.util.Log;

/**
 * Broker between the camera button and the event service. Package
 * visibility hides BeatDrop's provider and bound service from the camera
 * apps, broadcast sender identity is not exposed, and SELinux denies
 * local sockets between apps, so the button starts this no-display
 * activity for a result instead. The system-supplied calling package
 * identifies the camera; only a trusted camera (sole UID owner,
 * platform-installed Pixel Camera or Google-signed Camera Go, module
 * loaded, device unlocked) starts the event, directly, with no dialog.
 * The activity finishes immediately and shows nothing.
 */
public final class CameraEventStartService extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String caller = getCallingPackage();
        int uid = -1;
        try {
            uid = getPackageManager().getPackageUid(caller, 0);
        } catch (Exception ignored) {}
        Log.i("BeatDropCamera", "BROKER_ACTIVITY caller=" + caller + " uid=" + uid);
        boolean started = false;
        if (caller != null && CameraBroker.trustedCaller(this, caller, uid)
                && CameraBroker.unlocked(this)) {
            PendingIntent start = EventStartCapability.issueForLocalStartRequest(this);
            if (start != null) {
                try {
                    start.send();
                    started = true;
                } catch (PendingIntent.CanceledException e) {
                    Log.i("BeatDropCamera", "BROKER_SEND_CANCELLED");
                }
            }
        }
        Log.i("BeatDropCamera", started ? "BROKER_ISSUED" : "BROKER_REJECTED");
        setResult(started ? RESULT_OK : RESULT_CANCELED);
        finish();
    }
}
