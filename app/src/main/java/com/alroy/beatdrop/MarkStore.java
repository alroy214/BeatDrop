package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Set;

/** Local selection metadata only; never stores or copies video bytes. */
final class MarkStore {
    private static final String LEGACY_KEY = "marked_video_uris";
    private static final String ORDERED_KEY = "marked_video_uris_ordered_v1";
    private final SharedPreferences preferences;
    MarkStore(Context context) {
        preferences = context.getSharedPreferences("local_video_marks", Context.MODE_PRIVATE);
    }
    VideoSelection load() {
        String ordered = preferences.getString(ORDERED_KEY, null);
        Set<String> legacy = ordered == null ? preferences.getStringSet(LEGACY_KEY, Set.of()) : Set.of();
        return VideoSelection.fromStored(ordered, legacy);
    }
    void save(VideoSelection selection) {
        preferences.edit().putString(ORDERED_KEY, selection.orderedStorage()).apply();
    }
    boolean markConfirmed(String uri) {
        if (!VideoAttachment.isLocalVideo(uri)) return false;
        VideoSelection selection = load();
        selection.setMarked(uri, true);
        return preferences.edit().putString(ORDERED_KEY, selection.orderedStorage()).commit();
    }
    void mark(String uri) {
        VideoSelection selection = load();
        selection.setMarked(uri, true);
        save(selection);
    }
}
