package com.alroy.beatdrop;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Legacy broker activity, kept only for compatibility: the camera
 * button must not use it. Starting any activity from the camera, even
 * this no-display one, pauses Pixel Camera and resets an in-progress
 * video on the physical device (Camera Go tolerates the pause, which
 * is why the emulator proof passed while filming broke). The button
 * now reaches BeatDrop over Binder instead: CameraEventProvider
 * first, CameraEventBrokerService as fallback, neither of which
 * touches the camera activity lifecycle. This activity applies the
 * same gesture through the same trust check if anything still starts
 * it, and returns the resulting mode as its result.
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
        CameraBroker.Result result = CameraBroker.applyGesture(this, caller, uid, gesture);
        boolean applied = result.applied;
        if (applied && result.start != null) {
            try {
                result.start.send();
            } catch (PendingIntent.CanceledException e) {
                Log.i("BeatDropCamera", "BROKER_SEND_CANCELLED");
                applied = false;
            }
        }
        Log.i("BeatDropCamera", applied ? "BROKER_ISSUED mode=" + result.mode
                : "BROKER_REJECTED");
        setResult(applied ? RESULT_OK : RESULT_CANCELED,
                new Intent().putExtra(EXTRA_MODE, result.mode.name()));
        finish();
        overridePendingTransition(0, 0);
    }
}
