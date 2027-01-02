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
                    (m.anchorRefs().contains(ANCHOR_LINK_EXTRA) || m.anchorRefs().contains("extra_link_sharing_link_uri"))
                            || (m.name().equals("<clinit>")
                                    && m.anchorRefs().contains(ANCHOR_REFINEMENT_VM)));
            if (!anchored) continue;
            for (DexMethod m : c.methods()) {
                // Native share-sheet (Photos 7.67): anchored extra-link class
                // receives the link result as Object in a 2-arg callback.
                if (m.name().equals("a") && m.paramTypes().size() == 2
                        && m.paramTypes().get(0).equals("Ljava/lang/Object;")
                        && m.paramTypes().get(1).equals("Ljava/lang/Object;")
                        && m.returnType().equals("Ljava/lang/Object;")) {
                    receivers.add(new Receiver(c.name(), m.name(), m.paramTypes(), 1));
                    continue;
                }
                int index = m.paramTypes().indexOf(linkShareClass);
                if (index >= 0 && m.paramTypes().stream()
                        .filter(linkShareClass::equals).count() == 1) {
                    receivers.add(new Receiver(c.name(), m.name(),
                            m.paramTypes(), index));
                }
            }
        }
        {
            // Also capture at LinkShare construction: (shortUrl, _, flag).
            // On Photos 7.67 the anchored receiver is not called on Create
            // Link, so construction is the reliable capture point.
            linkShare.get(0).methods().stream()
                    .filter(m -> m.name().equals("<init>")
                            && m.paramTypes().size() == 3
                            && m.paramTypes().get(0).equals("Ljava/lang/String;")
                            && m.paramTypes().get(1).startsWith("L")
                            && !m.paramTypes().get(1).equals("Ljava/lang/String;")
                            && m.paramTypes().get(2).equals("Z"))
                    .forEach(m -> receivers.add(new Receiver(
                            linkShareClass, m.name(), m.paramTypes(), 0)));
        }
        // Native share-sheet (Photos 7.67): callback holder for the
        // unobfuscated link-sharing activity receives the result as Object.
        for (DexClass c : classes) {
            boolean nativeHolder = c.fields().stream().anyMatch(f ->
                    f.type().endsWith("/NativeShareSheetLinkSharingActionChipActivity;"));
            if (!nativeHolder) continue;
            for (DexMethod m : c.methods()) {
                if (m.name().equals("a") && m.paramTypes().size() == 2
                        && m.paramTypes().contains("Ljava/lang/Object;")
                        && m.returnType().equals("Ljava/lang/Object;")) {
                    Receiver r = new Receiver(c.name(), m.name(), m.paramTypes(),
                            m.paramTypes().indexOf("Ljava/lang/Object;"));
                    if (!receivers.contains(r)) receivers.add(r);
                }
            }
        }
        if (receivers.isEmpty()) return Optional.empty();
        return Optional.of(new Resolved(linkShareClass, List.copyOf(receivers)));
    }
}
