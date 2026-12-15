package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

final class EventStore {
    private final SharedPreferences preferences;
    EventStore(Context context) {
        preferences = context.getSharedPreferences("event_session", Context.MODE_PRIVATE);
    }
    boolean active() { return preferences.getBoolean("active", false); }
    Set<String> baseline() {
        return new LinkedHashSet<>(preferences.getStringSet("baseline", Set.of()));
    }
    Set<String> notified() {
        return new LinkedHashSet<>(preferences.getStringSet("notified",Set.of()));
    }
    boolean markNotified(String id) {
        if (!active() || !VideoAttachment.isLocalVideo(id)) return false;
        Set<String> current = notified();
        if (!current.add(id)) return true;
        return preferences.edit().putStringSet("notified",current).commit();
    }
    void start(Collection<String> ids) {
        preferences.edit().putStringSet("baseline", new LinkedHashSet<>(ids))
                .remove("notified").putBoolean("active", true).apply();
    }
    void stop() { preferences.edit().clear().apply(); }
}
