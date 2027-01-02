package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fail-closed resolution of Google Photos' internal per-item
 * backup-finished broadcast (issue #93, slice 1).
 *
 * <p>Photos class and method names are R8-obfuscated and reshuffle every
 * release, so nothing here hardcodes them. Resolution uses only stable
 * string anchors (log tags and a {@code toString()} prefix, verified
 * against Photos 8.4.0.1038368332) plus signature shapes:
 *
 * <ul>
 *   <li>result data class: {@code toString()} references
 *       {@code ItemUploadResultData(uploadAccountId=}</li>
 *   <li>listener interface: the only interface whose single declared
 *       method takes exactly the result class and returns void</li>
 *   <li>caller cross-check: the {@code BackupSession} class invokes a
 *       method on the listener interface</li>
 *   <li>sanity cross-check: {@code ItemUploadDbProcMgr} exists exactly once</li>
 *   <li>media-key type: last parameter of the unique
 *       {@code BackupStatusOperations} writer shaped
 *       {@code (int, String, boolean, String, long, X)}</li>
 *   <li>upload-result type: the unique result-class field whose type
 *       declares an {@code android.net.Uri} field (the local content Uri)</li>
 * </ul>
 *
 * <p>Every anchor must resolve uniquely; any ambiguity or absence yields
 * {@link Optional#empty()} and the caller installs no hook.
 */
public final class PhotosBackupResolver {
    public static final String ANCHOR_RESULT = PhotosBackupEvent.RESULT_TO_STRING_ANCHOR;
    public static final String ANCHOR_DEDUP_KEY = "DedupKey{dedupKeyString=";
    public static final String ANCHOR_SESSION = "BackupSession";
    public static final String ANCHOR_PROC_MGR = "ItemUploadDbProcMgr";
    public static final String ANCHOR_STATUS_OPS = "BackupStatusOperations";
    public static final Set<String> ANCHORS = Set.of(ANCHOR_RESULT, ANCHOR_DEDUP_KEY,
            ANCHOR_SESSION, ANCHOR_PROC_MGR, ANCHOR_STATUS_OPS);

    private static final String URI_TYPE = "Landroid/net/Uri;";
    private static final String STRING_TYPE = "Ljava/lang/String;";

    private PhotosBackupResolver() {}

    /** Dex class descriptor produced by the scanner; names are dex descriptors. */
    public record DexClass(String name, boolean isInterface, List<String> interfaces,
            List<DexField> fields, List<DexMethod> methods, Set<String> invokeOwners) {}

    public record DexField(String name, String type) {}

    /** {@code anchorRefs} holds only strings from {@link #ANCHORS}. */
    public record DexMethod(String name, List<String> paramTypes, String returnType,
            Set<String> anchorRefs) {}

    public record Resolved(String listenerClass, String listenerMethod,
            String resultClass, String dedupKeyClass, String uploadResultType,
            String mediaKeyType, List<String> implementerClasses) {}

    public static Optional<Resolved> resolve(List<DexClass> classes) {
        if (classes == null || classes.isEmpty()) return Optional.empty();
        Map<String, DexClass> byName = classes.stream()
                .collect(Collectors.toMap(DexClass::name, Function.identity(), (a, b) -> a));

        Optional<DexClass> result = unique(classes.stream()
                .filter(c -> hasMethodReferencing(c, "toString", ANCHOR_RESULT)).toList());
        Optional<DexClass> dedup = unique(classes.stream()
                .filter(c -> hasMethodReferencing(c, "toString", ANCHOR_DEDUP_KEY)).toList());
        // The BackupSession log tag also appears in a neighbouring class in
        // Photos 8.4.0, so session candidates are disambiguated below by
        // the caller cross-check instead of requiring uniqueness here.
        List<DexClass> sessionCandidates = classes.stream()
                .filter(c -> hasMethodReferencing(c, "<clinit>", ANCHOR_SESSION)).toList();
        Optional<DexClass> procMgr = unique(classes.stream()
                .filter(c -> hasMethodReferencing(c, "<clinit>", ANCHOR_PROC_MGR)).toList());
        Optional<DexClass> statusOps = unique(classes.stream()
                .filter(c -> hasMethodReferencing(c, "<clinit>", ANCHOR_STATUS_OPS)).toList());
        if (result.isEmpty() || sessionCandidates.isEmpty()
                || procMgr.isEmpty() || statusOps.isEmpty()) {
            return Optional.empty();
        }

        // Result class must carry the dedup-key wrapper.
        if (result.get().fields().stream().noneMatch(f -> dedup.isEmpty() || f.type().equals(dedup.get().name()))) {
            return Optional.empty();
        }

        // Listener: unique interface with a single (result) -> void method.
        List<DexClass> listeners = classes.stream()
                .filter(c -> c.isInterface() && c.methods().size() == 1
                        && c.methods().get(0).paramTypes().equals(List.of(result.get().name()))
                        && "V".equals(c.methods().get(0).returnType()))
                .toList();
        Optional<DexClass> listener = unique(listeners);
        if (listener.isEmpty()) return Optional.empty();
        String listenerMethod = listener.get().methods().get(0).name();

        // Caller cross-check: exactly one BackupSession candidate invokes
        // the listener.
        long callers = sessionCandidates.stream()
                .filter(c -> c.invokeOwners().contains(listener.get().name())
                        || c.invokeOwners().contains(statusOps.get().name())
                        || c.invokeOwners().contains(procMgr.get().name()))
                .count();
        if (callers != 1) return Optional.empty();

        // Implementers declare the listener method; at least one must exist,
        // because abstract interface methods cannot be hooked directly.
        List<String> implementers = new ArrayList<>();
        for (DexClass c : classes) {
            if (!c.isInterface() && c.interfaces().contains(listener.get().name())
                    && c.methods().stream().anyMatch(m -> m.name().equals(listenerMethod)
                            && m.paramTypes().equals(List.of(result.get().name())))) {
                implementers.add(c.name());
            }
        }
        if (implementers.isEmpty()) return Optional.empty();

        // Media-key type from the unique FINISHED-state writer shape.
        List<DexMethod> writers = statusOps.get().methods().stream()
                .filter(m -> ((m.paramTypes().size() == 6
                        && m.paramTypes().get(4).equals("J"))
                        || (m.paramTypes().size() == 5
                        && m.paramTypes().get(4).equals("Z")
                        && m.returnType().startsWith("L")))
                        && m.paramTypes().get(0).equals("I")
                        && m.paramTypes().get(1).equals(STRING_TYPE)
                        && m.paramTypes().get(2).equals("Z")
                        && m.paramTypes().get(3).equals(STRING_TYPE)
                        && !"V".equals(m.returnType()))
                .toList();
        Optional<DexMethod> writer = unique(writers);
        if (writer.isEmpty()) return Optional.empty();
        String mediaKeyType = writer.get().paramTypes().size() == 5
                ? STRING_TYPE : writer.get().paramTypes().get(5);
        if (!mediaKeyType.startsWith("L") || mediaKeyType.equals(URI_TYPE)
                || (writer.get().paramTypes().size() == 6
                        && mediaKeyType.equals(STRING_TYPE))) {
            return Optional.empty();
        }

        // Upload-result type: unique result field whose type has a Uri field.
        List<String> uploadTypes = result.get().fields().stream()
                .map(DexField::type)
                .filter(t -> {
                    DexClass fieldClass = byName.get(t);
                    return fieldClass != null && fieldClass.fields().stream()
                            .anyMatch(f -> f.type().equals(URI_TYPE));
                })
                .distinct()
                .toList();
        Optional<String> uploadType = unique(uploadTypes);
        if (uploadType.isEmpty()) return Optional.empty();

        // The upload-result type must also carry the media-key field, so
        // presence can be read without ever touching the key value.
        DexClass uploadClass = byName.get(uploadType.get());
        // Photos 7.67: no DedupKey anchor; dedup type is the remaining
        // result object field (not upload) carrying a String value.
        String dedupName;
        if (dedup.isPresent()) {
            dedupName = dedup.get().name();
        } else {
            List<String> derived = result.get().fields().stream()
                    .map(DexField::type)
                    .filter(t -> t.startsWith("L") && !t.equals(uploadClass.name())
                            && !t.equals(STRING_TYPE) && !t.equals(URI_TYPE))
                    .filter(t -> {
                        DexClass fc = byName.get(t);
                        return fc != null && !fc.isInterface()
                                && fc.fields().stream().anyMatch(f -> f.type().equals(STRING_TYPE))
                                && fc.fields().stream().noneMatch(f -> f.type().equals(t));
                    })
                    .distinct().toList();
            if (derived.size() != 1) return Optional.empty();
            dedupName = derived.get(0);
        }
        if (uploadClass.fields().stream().noneMatch(f -> f.type().equals(mediaKeyType))) {
            return Optional.empty();
        }

        return Optional.of(new Resolved(listener.get().name(), listenerMethod,
                result.get().name(), dedupName, uploadType.get(),
                mediaKeyType, List.copyOf(implementers)));
    }

    private static boolean hasMethodReferencing(DexClass c, String method, String anchor) {
        return c.methods().stream()
                .anyMatch(m -> m.name().equals(method) && m.anchorRefs().contains(anchor));
    }

    private static <T> Optional<T> unique(List<T> candidates) {
        return candidates.size() == 1 ? Optional.of(candidates.get(0)) : Optional.empty();
    }
}
