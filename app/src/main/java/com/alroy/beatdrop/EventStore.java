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
    void observe(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }
    void unobserve(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }
    Set<String> baseline() {
        return new LinkedHashSet<>(preferences.getStringSet("baseline", Set.of()));
    }
    void start(Collection<String> ids) {
        preferences.edit().putStringSet("baseline", new LinkedHashSet<>(ids))
                .putBoolean("active", true).apply();
    }
    void stop() { preferences.edit().clear().apply(); }
}
