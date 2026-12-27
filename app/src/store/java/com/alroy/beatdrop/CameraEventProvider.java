package com.alroy.beatdrop;

import android.content.Context;

/**
 * Store build stub: there is no camera-button broker to make reachable
 * (the component is removed from the store manifest), so opening
 * BeatDrop grants nothing to any camera app.
 */
final class CameraEventProvider {
    private CameraEventProvider() {}

    static void grantToCameras(Context context) {}
}
