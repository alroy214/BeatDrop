package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Explicit local labels, not contact discovery or a send instruction. */
final class Recipients {
    private Recipients() {}
    static List<String> parse(String raw) {
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        for (String line : raw.split("\\R")) {
            String label = line.trim();
            if (label.isEmpty()) continue;
            if (label.length() > 100 || label.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Invalid recipient");
            labels.add(label);
            if (labels.size() > 30) throw new IllegalArgumentException("Too many recipients");
        }
        return List.copyOf(labels);
    }
    static Map<String, List<String>> groups(Collection<String> marked,
            Map<String, List<String>> assignments) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String id : new LinkedHashSet<>(marked)) {
            if (!VideoAttachment.isLocalVideo(id)) continue;
            for (String label : new LinkedHashSet<>(assignments.getOrDefault(id, List.of()))) {
                groups.computeIfAbsent(label, key -> new ArrayList<>()).add(id);
            }
        }
        groups.replaceAll((key, ids) -> List.copyOf(ids));
        return groups;
    }
}
