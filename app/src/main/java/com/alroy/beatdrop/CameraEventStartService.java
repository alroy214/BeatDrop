package com.alroy.beatdrop;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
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
 * loaded, device unlocked) drives the event, directly, with no dialog
 * and no enrollment or prerequisite gate. Short tap toggles one-video
 * mode, long press starts a persistent event. The activity is
 * no-history with preview and transition animations disabled, finishes
 * immediately, and never takes the user out of filming: the camera
 * stays foreground. The resulting mode returns as the activity result
 * so the button can show the current state.
 */
public final class CameraEventStartService extends Activity {
    static final String EXTRA_GESTURE = "com.alroy.beatdrop.CAMERA_GESTURE";
    static final String EXTRA_MODE = "com.alroy.beatdrop.CAMERA_MODE";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        overridePendingTransition(0, 0);
        String caller = getCallingPackage();
        int uid = -1;
        try {
            uid = getPackageManager().getPackageUid(caller, 0);
        } catch (Exception ignored) {}
        EventMode.Gesture gesture = "LONG_PRESS".equals(
                getIntent() == null ? null : getIntent().getStringExtra(EXTRA_GESTURE))
                ? EventMode.Gesture.LONG_PRESS : EventMode.Gesture.TAP;
        Log.i("BeatDropCamera", "BROKER_ACTIVITY caller=" + caller + " uid=" + uid
                + " gesture=" + gesture);
        EventStore events = new EventStore(this);
        EventMode result = events.mode();
        boolean applied = false;
        if (caller != null && CameraBroker.trustedCaller(this, caller, uid)
                && CameraBroker.unlocked(this)) {
            EventMode target = EventMode.next(events.mode(), gesture);
            if (target == EventMode.OFF) {
                events.stop();
                stopService(new Intent(this, EventMonitorService.class));
                EventControl.refreshSurfaces(this);
                result = EventMode.OFF;
                applied = true;
            } else {
                PendingIntent start =
                        EventStartCapability.issueForLocalStartRequest(this, target);
                if (start != null) {
                    try {
                        start.send();
                        result = target;
                        applied = true;
                    } catch (PendingIntent.CanceledException e) {
                        Log.i("BeatDropCamera", "BROKER_SEND_CANCELLED");
                    }
                }
            }
        }
        Log.i("BeatDropCamera", applied ? "BROKER_ISSUED mode=" + result : "BROKER_REJECTED");
        setResult(applied ? RESULT_OK : RESULT_CANCELED,
                new Intent().putExtra(EXTRA_MODE, result.name()));
        finish();
        overridePendingTransition(0, 0);
    }
}
