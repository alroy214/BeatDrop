package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/**
 * Ordered-broadcast twin of the broker provider. Package visibility hides
 * the provider from the camera apps (they cannot declare BeatDrop in
 * <queries>), but an explicit broadcast reaches this receiver, and the
 * one-use start command returns in the result extras for the visible
 * camera window to send. Sender identity is verified exactly as the
 * provider verifies its Binder caller; below API 34 the sender is not
 * exposed, so this path fails closed there.
 */
public final class CameraEventStartReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Log.i("BeatDropCamera", "BROKER_RECEIVER sdk=" + Build.VERSION.SDK_INT
                + " action=" + (intent == null ? null : intent.getAction())
                + " sentFrom=" + (Build.VERSION.SDK_INT >= 34 ? getSentFromPackage() : "n/a")
                + " sentUid=" + (Build.VERSION.SDK_INT >= 34 ? getSentFromUid() : -1));
        if (intent == null || !CameraEventPolicy.ISSUE_START_ACTION.equals(intent.getAction())
                || Build.VERSION.SDK_INT < 34
                || !CameraEventStartProvider.trustedCaller(context,
                        getSentFromPackage(), getSentFromUid())
                || !CameraEventStartProvider.unlocked(context)) {
            Log.i("BeatDropCamera", "BROKER_REJECTED");
            return;
        }
        PendingIntent start = EventStartCapability.issueForLocalStartRequest(context);
        if (start == null) {
            Log.i("BeatDropCamera", "BROKER_NOT_READY");
            return;
        }
        Bundle out = new Bundle();
        out.putParcelable(CameraEventPolicy.START_COMMAND, start);
        setResultExtras(out);
        Log.i("BeatDropCamera", "BROKER_ISSUED");
    }
}
