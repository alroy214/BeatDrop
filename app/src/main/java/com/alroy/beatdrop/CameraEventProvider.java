package com.alroy.beatdrop;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;

/**
 * No-activity transport between the camera button and the event service.
 * Starting any activity from the camera (even a no-display broker)
 * pauses Pixel Camera and resets an in-progress video, so the button
 * calls this provider instead: a Binder call never touches the camera
 * activity lifecycle. Package visibility hides this provider from the
 * camera apps, which cannot declare BeatDrop in their {@code <queries>},
 * and an explicit-authority call does not bypass that (the provider
 * reads as unknown). A URI grant from BeatDrop itself makes exactly
 * this authority reachable to exactly the two camera packages, so
 * {@link #grantToCameras} runs whenever BeatDrop is opened and when
 * this provider is created; the caller trust check in {@link #call}
 * is unchanged either way. If no grant is in force (for example after
 * a reboot before BeatDrop is opened) the call fails before reaching
 * here and the button falls back to the explicit bound service, also
 * without an activity launch. No media or session data is exposed;
 * only the resulting mode and, for a start, the one-use start command
 * the visible camera window sends (a background BeatDrop process may
 * not start a foreground service itself).
 */
public final class CameraEventProvider extends ContentProvider {
    static final String AUTHORITY_SUFFIX = ".camera";
    static final String METHOD_GESTURE = "cameraGesture";
    static final String KEY_MODE = "com.alroy.beatdrop.CAMERA_MODE";
    static final String KEY_APPLIED = "com.alroy.beatdrop.CAMERA_APPLIED";
    static final String KEY_START = "com.alroy.beatdrop.CAMERA_START";

    static Uri uriFor(String owner) {
        return new Uri.Builder().scheme("content")
                .authority(owner + AUTHORITY_SUFFIX).build();
    }

    static void grantToCameras(Context context) {
        Uri uri = uriFor(context.getPackageName());
        // Only read/write/prefix are grantable here. The earlier attempt
        // also passed FLAG_GRANT_PERSISTABLE_URI_PERMISSION, which is
        // only for document providers and does not make this grant
        // persist; grants last until revoke or reboot, hence the bound
        // service fallback in the button.
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        for (String camera : new String[]{CameraEventPolicy.CAMERA,
                CameraEventPolicy.CAMERA_GO}) {
            try {
                context.grantUriPermission(camera, uri, flags);
                Log.i("BeatDropCamera", "BROKER_GRANT camera=" + camera + " ok=true");
            } catch (RuntimeException e) {
                // Camera absent: nothing to grant, broker stays unreachable
                // for it and the trust check would reject it anyway.
                Log.i("BeatDropCamera", "BROKER_GRANT camera=" + camera
                        + " ok=false failed=" + e.getClass().getSimpleName());
            }
        }
    }

    @Override public boolean onCreate() {
        Context context = getContext();
        if (context != null) grantToCameras(context);
        return true;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        String caller = getCallingPackage();
        int uid = Binder.getCallingUid();
        EventMode.Gesture gesture = "LONG_PRESS".equals(arg)
                ? EventMode.Gesture.LONG_PRESS : EventMode.Gesture.TAP;
        Log.i("BeatDropCamera", "PROVIDER_CALL caller=" + caller + " uid=" + uid
                + " gesture=" + gesture);
        Bundle out = new Bundle();
        if (context == null || !METHOD_GESTURE.equals(method)) {
            Log.i("BeatDropCamera", "PROVIDER_REJECTED");
            out.putString(KEY_MODE, EventMode.OFF.name());
            out.putBoolean(KEY_APPLIED, false);
            return out;
        }
        CameraBroker.Result result =
                CameraBroker.applyGesture(context, caller, uid, gesture);
        Log.i("BeatDropCamera", result.applied
                ? "PROVIDER_ISSUED mode=" + result.mode : "PROVIDER_REJECTED");
        out.putString(KEY_MODE, result.mode.name());
        out.putBoolean(KEY_APPLIED, result.applied);
        if (result.start != null) out.putParcelable(KEY_START, result.start);
        return out;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection,
            String[] args) { return 0; }
}
