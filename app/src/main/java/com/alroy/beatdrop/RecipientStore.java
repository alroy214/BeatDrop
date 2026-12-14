package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class RecipientStore {
    private final SharedPreferences preferences;
    RecipientStore(Context context) {
        preferences = context.getSharedPreferences("local_video_recipients", Context.MODE_PRIVATE);
    }
    List<String> get(String id) {
        if (!VideoAttachment.isLocalVideo(id)) return List.of();
        return Recipients.parse(preferences.getString(id, ""));
    }
    void put(String id, List<String> labels) {
        if (!VideoAttachment.isLocalVideo(id)) throw new IllegalArgumentException("Invalid video");
        if (labels.isEmpty()) preferences.edit().remove(id).apply();
        else preferences.edit().putString(id, String.join("\n", labels)).apply();
    }
    Map<String, List<String>> forIds(List<String> ids) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (String id : ids) result.put(id, get(id));
        return result;
    }
}
