package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Event boundaries use a baseline of visible media IDs, not timestamp matching. */
final class EventSession {
    private EventSession() {}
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
