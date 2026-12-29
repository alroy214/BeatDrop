package com.alroy.beatdrop.xposed;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import com.alroy.beatdrop.PhotosBackupProvider;
import io.github.libxposed.api.XposedModule;

/** Sends backup/link detections from inside Google Photos back to BeatDrop. */
final class PhotosSignal {
    private static final String[] AUTHORITIES = {
        "com.alroy.beatdrop.preview.photos_backup",
        "com.alroy.beatdrop.photos_backup"
    };

    private PhotosSignal() {}

    static void send(XposedModule xposed, String method, String clipUri, String link) {
        new Thread(() -> {
            try {
                Object app = Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null);
                if (!(app instanceof Context)) return;
                Bundle extras = new Bundle();
                if (clipUri != null) extras.putString(PhotosBackupProvider.EXTRA_CLIP_URI, clipUri);
                if (link != null) extras.putString(PhotosBackupProvider.EXTRA_LINK, link);
                for (String authority : AUTHORITIES) {
                    try {
                        Bundle result = ((Context) app).getContentResolver().call(
                                Uri.parse("content://" + authority), method, null, extras);
                        if (result != null) {
                            xposed.log(android.util.Log.INFO, null, "BeatDrop Photos signal " + method + " delivered");
                            return;
                        }
                    } catch (Throwable ignored) {
                        // Try the other applicationId variant.
                    }
                }
            } catch (Throwable t) {
                xposed.log(android.util.Log.INFO, null, "BeatDrop Photos signal failed: " + t);
            }
        }, "beatdrop-photos-signal").start();
    }
}
