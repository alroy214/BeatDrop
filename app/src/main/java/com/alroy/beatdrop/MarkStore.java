package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashSet;
import java.util.Set;

/** Local selection metadata only; never stores or copies video bytes. */
final class MarkStore {
    private static final String KEY = "marked_video_uris";
    private final SharedPreferences preferences;
    MarkStore(Context context) {
        preferences = context.getSharedPreferences("local_video_marks", Context.MODE_PRIVATE);
    }
    VideoSelection load() { return new VideoSelection(preferences.getStringSet(KEY, Set.of())); }
    void save(VideoSelection selection) {
        preferences.edit().putStringSet(KEY, new LinkedHashSet<>(selection.snapshot())).apply();
    }
    void mark(String uri) {
        VideoSelection selection = load();
        selection.setMarked(uri, true);
        save(selection);
    }
}
