package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Ordered, deduplicated selection; unavailable marks are never silently dropped. */
final class VideoSelection {
    private final Set<String> marked = new LinkedHashSet<>();

    VideoSelection(Collection<String> saved) {
        for (String id : saved) if (VideoAttachment.isLocalVideo(id)) marked.add(id);
    }
    static VideoSelection fromStored(String ordered, Collection<String> legacy) {
        if (ordered != null) return new VideoSelection(List.of(ordered.split("\\n", -1)));
        // The old set has no recoverable selection order. Be deterministic until saved.
        List<String> sorted = new ArrayList<>();
        for (String id : legacy) if (VideoAttachment.isLocalVideo(id)) sorted.add(id);
        Collections.sort(sorted);
        return new VideoSelection(sorted);
    }
    String orderedStorage() { return String.join("\n", marked); }

    boolean contains(String id) { return marked.contains(id); }
    void setMarked(String id, boolean selected) {
        if (!VideoAttachment.isLocalVideo(id)) throw new IllegalArgumentException("Invalid video URI");
        if (selected) marked.add(id); else marked.remove(id);
    }
    void clear() { marked.clear(); }
    List<String> snapshot() { return List.copyOf(marked); }
    boolean allAvailable(Collection<String> available) { return available.containsAll(marked); }
    boolean matchesRecipientReview(List<String> reviewedMarks, List<String> reviewedGroup,
            List<String> currentGroup, Collection<String> available) {
        return !reviewedGroup.isEmpty() && snapshot().equals(reviewedMarks)
                && reviewedGroup.equals(currentGroup) && available.containsAll(reviewedGroup);
    }
    boolean matchesReview(List<String> reviewed, Collection<String> available) {
        return !reviewed.isEmpty() && snapshot().equals(reviewed) && allAvailable(available);
    }
}
