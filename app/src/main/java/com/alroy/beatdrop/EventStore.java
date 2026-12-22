package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

final class EventStore {
    private final SharedPreferences preferences;
    // A process that died cannot prove that its foreground monitor is still running.
    private static volatile String requestedGeneration;
    private static volatile String acknowledgedGeneration;
    EventStore(Context context) {
        preferences = context.getSharedPreferences("event_session", Context.MODE_PRIVATE);
    }
    String generation() { return requestedGeneration; }
    boolean isCurrent(String generation) { return generation != null && generation.equals(requestedGeneration); }
    boolean requested() { return requestedGeneration != null; }
    boolean active() { return isCurrent(acknowledgedGeneration); }
    void observe(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }
    void unobserve(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }
    Set<String> baseline() {
        return new LinkedHashSet<>(preferences.getStringSet("baseline", Set.of()));
    }
    String start(Collection<String> ids) {
        synchronized (EventStore.class) {
            if (requested()) return null;
            String next = UUID.randomUUID().toString();
            requestedGeneration = next;
            acknowledgedGeneration = null;
            preferences.edit().putStringSet("baseline", new LinkedHashSet<>(ids))
                    .putBoolean("active", false).apply();
            return next;
        }
    }
    boolean acknowledge(String generation) {
        synchronized (EventStore.class) {
            if (!isCurrent(generation)) return false;
            acknowledgedGeneration = generation;
            preferences.edit().putBoolean("active", true).apply();
            return true;
        }
    }
    boolean stopIfGeneration(String generation) {
        synchronized (EventStore.class) {
            if (!isCurrent(generation)) return false;
            requestedGeneration = null;
            acknowledgedGeneration = null;
            preferences.edit().clear().apply();
            return true;
        }
    }
    void stop() { stopIfGeneration(generation()); }
}
