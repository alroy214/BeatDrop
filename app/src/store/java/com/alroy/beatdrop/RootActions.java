package com.alroy.beatdrop;

import android.content.Context;

/**
 * Store build stub: BeatDrop Store never runs privileged commands and
 * never restarts other apps. The Settings actions that call this are
 * hidden behind BuildConfig.STORE; these no-ops only keep the shared
 * sources compiling without the real implementation.
 */
final class RootActions {
    interface Callback { void onResult(boolean ok, int detail); }

    private RootActions() {}

    static void checkRoot(Context context, Callback callback) {
        callback.onResult(false, CapabilityTier.RootState.NOT_FOUND.ordinal());
    }

    static void restartCameras(Context context, Callback callback) {
        callback.onResult(false, 0);
    }
}
