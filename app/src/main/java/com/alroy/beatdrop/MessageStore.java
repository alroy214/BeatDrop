package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;

final class MessageStore {
    private final SharedPreferences prefs;
    MessageStore(Context c) { prefs = c.getSharedPreferences("share_message", Context.MODE_PRIVATE); }
    String global() { return prefs.getString("default", ShareMessage.DEFAULT); }
    String forVideo(String id) { return prefs.getString("video:"+id, global()); }
    boolean hasOverride(String id) { return prefs.contains("video:"+id); }
    String render(String id,String link) { return ShareMessage.render(forVideo(id),link); }
    void saveGlobal(String raw) { prefs.edit().putString("default",ShareMessage.template(raw)).apply(); }
    void saveVideo(String id,String raw) {
        if (!VideoAttachment.isLocalVideo(id)) throw new IllegalArgumentException("Invalid video");
        prefs.edit().putString("video:"+id,ShareMessage.template(raw)).apply();
    }
    void resetVideo(String id) { prefs.edit().remove("video:"+id).apply(); }
}
