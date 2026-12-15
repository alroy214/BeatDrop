package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;

final class PhotosLinkStore {
    private final SharedPreferences preferences;
    private final Context context;
    PhotosLinkStore(Context context) {
        this.context=context.getApplicationContext();
        preferences = context.getSharedPreferences("photos_links", Context.MODE_PRIVATE);
    }
    String get(String videoId) { return preferences.getString(videoId, ""); }
    void save(String videoId, String raw) {
        if (!VideoAttachment.isLocalVideo(videoId)) throw new IllegalArgumentException("Invalid video");
        if (raw.trim().isEmpty()) preferences.edit().remove(videoId).apply();
        else preferences.edit().putString(videoId, PhotosLink.validate(raw)).apply();
        ResolverSync.schedule(context);
    }
}
