package com.alroy.beatdrop;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.util.HashMap;
import java.util.Map;

/** A one-video event may mark only one newly added, finalized row visibly owned by enrolled Camera.
 * Missing attribution, ambiguous candidates, version/volume changes fail closed. */
final class CameraSingleVideo {
    record Boundary(String version, long generation) {}
    record Candidate(String uri, String volume, long id) {}
    record Result(boolean unavailable, Candidate candidate) {}
    private final Map<String, Boundary> volumes;
    private CameraSingleVideo(Map<String, Boundary> volumes) { this.volumes = Map.copyOf(volumes); }
    static CameraSingleVideo snapshot(Context c) {
        if (Build.VERSION.SDK_INT < 30) return null;
        Map<String, Boundary> map = new HashMap<>();
        for (String volume : MediaStore.getExternalVolumeNames(c)) {
            String version = MediaStore.getVersion(c, volume);
            long generation = MediaStore.getGeneration(c, volume);
            if (version == null || generation < 0) return null;
            map.put(volume, new Boundary(version, generation));
        }
        return map.isEmpty() ? null : new CameraSingleVideo(map);
    }
    Result find(Context c) {
        if (Build.VERSION.SDK_INT < 30 || !volumes.keySet().equals(MediaStore.getExternalVolumeNames(c)))
            return new Result(true, null);
        Candidate selected = null;
        for (Map.Entry<String, Boundary> entry : volumes.entrySet()) {
            String volume = entry.getKey();
            Boundary before = entry.getValue();
            if (!before.version().equals(MediaStore.getVersion(c, volume))) return new Result(true, null);
            Uri base = MediaStore.Video.Media.getContentUri(volume);
            String[] cols = {"_id", "owner_package_name", "generation_added", "is_pending", "is_trashed", "duration", "_size"};
            try (Cursor cursor = c.getContentResolver().query(base, cols, "generation_added > ?",
                    new String[]{Long.toString(before.generation())}, null)) {
                if (cursor == null) return new Result(true, null);
                while (cursor.moveToNext()) {
                    String owner = cursor.getString(1);
                    // The OS can omit owner for an inaccessible package. Never guess which video it is.
                    if (owner == null) return new Result(true, null);
                    if (!CameraEnrollment.CAMERA.equals(owner) || cursor.getInt(4) != 0) continue;
                    if (cursor.getInt(3) != 0 || cursor.getLong(5) <= 0 || cursor.getLong(6) <= 0)
                        return new Result(false, null);
                    if (selected != null) return new Result(true, null);
                    long id = cursor.getLong(0);
                    selected = new Candidate(ContentUris.withAppendedId(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString(), volume, id);
                }
            }
        }
        if (selected == null) return new Result(false, null);
        // The local app's selection keys are aggregate-external URIs. Do not mark a different volume.
        String[] fields = {"_id", "volume_name", "owner_package_name", "is_pending", "is_trashed", "duration", "_size"};
        try (Cursor cursor = c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                fields, "_id = ?", new String[]{Long.toString(selected.id())}, null)) {
            if (cursor == null || !cursor.moveToFirst()
                    || !selected.volume().equals(cursor.getString(1))
                    || !CameraEnrollment.CAMERA.equals(cursor.getString(2))
                    || cursor.getInt(3) != 0 || cursor.getInt(4) != 0
                    || cursor.getLong(5) <= 0 || cursor.getLong(6) <= 0 || cursor.moveToNext())
                return new Result(true, null);
        }
        return new Result(false, selected);
    }
}
