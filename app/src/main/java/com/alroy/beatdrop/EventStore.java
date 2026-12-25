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
    boolean active() { return mode() != EventMode.OFF; }
    EventMode mode() {
        String stored = preferences.getString("mode", null);
        if (stored != null) return EventMode.parse(stored);
        // Sessions started before modes existed are persistent events.
        return preferences.getBoolean("active", false) ? EventMode.PERSISTENT : EventMode.OFF;
    }
    long startedAt() { return preferences.getLong("started_at", 0); }
    Set<String> baseline() {
        return new LinkedHashSet<>(preferences.getStringSet("baseline", Set.of()));
    }
    void start(Collection<String> ids) { start(ids, EventMode.PERSISTENT); }
    Set<String> notified() {
        return new LinkedHashSet<>(preferences.getStringSet("notified", Set.of()));
    }
    void markNotified(Collection<String> ids) {
        Set<String> next = notified(); next.addAll(ids);
        preferences.edit().putStringSet("notified", next).apply();
    }
    void start(Collection<String> ids, EventMode mode) {
        EventStartCapability.TICKETS.invalidate();
        preferences.edit().putStringSet("baseline", new LinkedHashSet<>(ids))
                .putStringSet("notified", Set.of())
                .putBoolean("active", mode != EventMode.OFF)
                .putString("mode", mode.name())
                .putLong("started_at", System.currentTimeMillis()).apply();
    }
    /** Change mode without touching the baseline (one-video upgraded by long press). */
    void setMode(EventMode mode) {
        preferences.edit().putBoolean("active", mode != EventMode.OFF)
                .putString("mode", mode.name()).apply();
    }
    /** Videos finished while a BeatDrop mode was active; survives stop. */
    Set<String> captured() {
        return new LinkedHashSet<>(preferences.getStringSet("captured", Set.of()));
    }
    void markCaptured(Collection<String> ids) {
        Set<String> next = captured(); next.addAll(ids);
        preferences.edit().putStringSet("captured", next).apply();
    }
    /** Captured videos the owner dismissed as not wanted. */
    Set<String> dismissed() {
        return new LinkedHashSet<>(preferences.getStringSet("dismissed", Set.of()));
    }
    void dismiss(String id) {
        Set<String> next = dismissed(); next.add(id);
        preferences.edit().putStringSet("dismissed", next).apply();
    }
    void stop() {
        EventStartCapability.TICKETS.invalidate();
        // Captured/dismissed are the Home needs-recipients registry, not
        // session state: ending the event must not forget its videos.
        preferences.edit().remove("baseline").remove("notified").remove("started_at")
                .remove("active").remove("mode").apply();
    }
}
