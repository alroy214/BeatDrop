package com.alroy.beatdrop;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class LocalMedia {
    private LocalMedia() {}
    record Clip(String id, String name, long recordedMillis, long durationMillis) {}
    static List<Clip> read(ContentResolver resolver) {
        Uri base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] fields = {"_id", "_display_name", "datetaken", "date_added", "duration"};
        List<Clip> result = new ArrayList<>();
        try (Cursor cursor = resolver.query(base, fields, null, null, "date_added DESC, _id DESC")) {
            if (cursor == null) throw new IllegalStateException("MediaStore unavailable");
            while (cursor.moveToNext()) {
                long recorded = cursor.getLong(2);
                if (recorded <= 0) recorded = cursor.getLong(3) * 1000;
                result.add(new Clip(ContentUris.withAppendedId(base, cursor.getLong(0)).toString(),
                        cursor.getString(1), recorded, cursor.getLong(4)));
            }
        }
        return List.copyOf(result);
    }
    static void verifyReadable(ContentResolver resolver, List<String> ids) throws IOException {
        for (String id : ids) {
            if (!VideoAttachment.isLocalVideo(id)) throw new IOException("Invalid attachment");
            try (AssetFileDescriptor file = resolver.openAssetFileDescriptor(Uri.parse(id), "r")) {
                if (file == null) throw new IOException("Unavailable attachment");
            }
        }
    }
}
