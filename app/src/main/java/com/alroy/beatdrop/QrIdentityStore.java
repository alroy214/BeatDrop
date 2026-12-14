package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;

final class QrIdentityStore {
    private final SharedPreferences preferences;
    QrIdentityStore(Context context) {
        preferences = context.getSharedPreferences("qr_identities", Context.MODE_PRIVATE);
    }
    synchronized String getOrCreate(String video) {
        if (!VideoAttachment.isLocalVideo(video)) throw new IllegalArgumentException("Invalid video");
        String existing = preferences.getString(video, null);
        if (existing != null) { QrIdentity.localPayload(existing); return existing; }
        String id = QrIdentity.create();
        if (!preferences.edit().putString(video, id).commit())
            throw new IllegalStateException("Cannot persist identity");
        return id;
    }
}
