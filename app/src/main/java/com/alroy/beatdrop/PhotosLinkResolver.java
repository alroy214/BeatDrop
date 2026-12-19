package com.alroy.beatdrop;

import com.alroy.beatdrop.PhotosBackupResolver.DexClass;
import com.alroy.beatdrop.PhotosBackupResolver.DexMethod;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Fail-closed resolution of Google Photos' share-link result and the
 * methods that receive it (issue #93, slice 2 fallback capture).
 *
 * <p>Stable string anchors only, verified against Photos
 * 8.4.0.1038368332: the result class {@code toString()} prefix
 * {@code LinkShare(shortUrl=}, the share-extra key
 * {@code extra_link_sharing_link_uri}, and the
 * {@code LinkSharingRefinementVM} log tag. A receiver is a declared
 * method taking the link-share class in a class that references the
 * share-extra key or carries the refinement log tag. Obfuscated names
 * are never hardcoded; a non-unique link-share class or zero receivers
 * yields {@link Optional#empty()} and nothing is hooked.
 */
public final class PhotosLinkResolver {
    public static final String ANCHOR_LINK_SHARE =
            PhotosLinkCapture.LINK_SHARE_TO_STRING_ANCHOR;
    public static final String ANCHOR_LINK_EXTRA = "extra_link_sharing_link_uri";
    public static final String ANCHOR_REFINEMENT_VM = "LinkSharingRefinementVM";
    public static final Set<String> ANCHORS = Set.of(
            ANCHOR_LINK_SHARE, ANCHOR_LINK_EXTRA, ANCHOR_REFINEMENT_VM);

    private PhotosLinkResolver() {}

    /** One hookable receiver: owner class, method name, argument index. */
    public record Receiver(String ownerClass, String methodName,
            List<String> paramTypes, int linkShareArgIndex) {}

    public record Resolved(String linkShareClass, List<Receiver> receivers) {}

    public static Optional<Resolved> resolve(List<DexClass> classes) {
        if (classes == null || classes.isEmpty()) return Optional.empty();
        List<DexClass> linkShare = classes.stream()
                .filter(c -> c.methods().stream().anyMatch(m ->
                        m.name().equals("toString")
                                && m.anchorRefs().contains(ANCHOR_LINK_SHARE)))
                .toList();
        if (linkShare.size() != 1) return Optional.empty();
        String linkShareClass = linkShare.get(0).name();

        List<Receiver> receivers = new ArrayList<>();
        for (DexClass c : classes) {
            if (c.isInterface() || c.name().equals(linkShareClass)) continue;
            boolean anchored = c.methods().stream().anyMatch(m ->
                    m.anchorRefs().contains(ANCHOR_LINK_EXTRA)
                            || (m.name().equals("<clinit>")
                                    && m.anchorRefs().contains(ANCHOR_REFINEMENT_VM)));
            if (!anchored) continue;
            for (DexMethod m : c.methods()) {
                int index = m.paramTypes().indexOf(linkShareClass);
                if (index >= 0 && m.paramTypes().stream()
                        .filter(linkShareClass::equals).count() == 1) {
                    receivers.add(new Receiver(c.name(), m.name(),
                            m.paramTypes(), index));
                }
            }
        }
        if (receivers.isEmpty()) return Optional.empty();
        return Optional.of(new Resolved(linkShareClass, List.copyOf(receivers)));
    }
}
