package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Event boundaries use a baseline of visible media IDs, not timestamp matching. */
final class EventSession {
    private EventSession() {}

    /** Process-owned request identity; a start is not active until acknowledged. */
    static final class Generation {
        private String requested;
        private String acknowledged;
        synchronized String current() { return requested; }
        synchronized boolean isCurrent(String id) { return id != null && id.equals(requested); }
        synchronized boolean active() { return isCurrent(acknowledged); }
        synchronized boolean request(String id) {
            if (id == null || requested != null) return false;
            requested = id;
            acknowledged = null;
            return true;
        }
        synchronized boolean acknowledge(String id) {
            if (!isCurrent(id)) return false;
            acknowledged = id;
            return true;
        }
        synchronized boolean stop(String id) {
            if (!isCurrent(id)) return false;
            requested = null;
            acknowledged = null;
            return true;
        }
    }
    /** An ongoing event defaults to its own clips on a fresh launch, not a recreation. */
    static boolean restoreEventOnly(boolean active, Boolean savedSelection) {
        return active && (savedSelection == null || savedSelection);
    }

    static List<String> newVideos(Collection<String> baseline, Collection<String> visible) {
        Set<String> existing = new LinkedHashSet<>(baseline);
        List<String> result = new ArrayList<>();
        for (String id : new LinkedHashSet<>(visible)) {
            if (VideoAttachment.isLocalVideo(id) && !existing.contains(id)) result.add(id);
        }
        return List.copyOf(result);
    }
}
