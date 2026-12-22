package com.alroy.beatdrop;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Ordered, deduplicated selection; unavailable marks are never silently dropped. */
final class VideoSelection {
    private final Set<String> marked = new LinkedHashSet<>();

    VideoSelection(Collection<String> saved) {
        for (String id : saved) if (VideoAttachment.isLocalVideo(id)) marked.add(id);
    }
    boolean contains(String id) { return marked.contains(id); }
    void setMarked(String id, boolean selected) {
        if (!VideoAttachment.isLocalVideo(id)) throw new IllegalArgumentException("Invalid video URI");
        if (selected) marked.add(id); else marked.remove(id);
    }
    void clear() { marked.clear(); }
    List<String> snapshot() { return List.copyOf(marked); }
    boolean allAvailable(Collection<String> available) { return available.containsAll(marked); }
    boolean matchesReview(List<String> reviewed, Collection<String> available) {
        return !reviewed.isEmpty() && snapshot().equals(reviewed) && allAvailable(available);
    }
}
