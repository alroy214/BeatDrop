package com.alroy.beatdrop;

import java.util.Optional;

/**
 * One Google Photos per-item backup-finished broadcast, reduced to the
 * fields BeatDrop may log or match on. Slice 1 of issue #93 is log-only:
 * no link creation, no sending, and the media key itself is never kept,
 * only whether one was present.
 *
 * <p>The dedup key and flags are parsed from the result object's
 * {@code toString()} because its format is a stable anchor
 * ({@code ItemUploadResultData(uploadAccountId=..., dedupKey=...,
 * inLockedFolder=..., isLocalPrivateMedia=..., mediaUploadResult=...)}),
 * unlike the obfuscated field names. Parsing stops at
 * {@code mediaUploadResult=} so nothing from the upload result object
 * (which may carry server identifiers) is retained.
 */
public record PhotosBackupEvent(String dedupKey, String contentUri,
        boolean mediaKeyPresent, boolean inLockedFolder, boolean localPrivateMedia) {

    public static final String RESULT_TO_STRING_ANCHOR = "ItemUploadResultData(uploadAccountId=";

    /** Parse defensively; any deviation from the anchored format yields empty. */
    public static Optional<PhotosBackupEvent> parse(String resultToString,
            String contentUri, boolean mediaKeyPresent) {
        if (resultToString == null || !resultToString.startsWith(RESULT_TO_STRING_ANCHOR)) {
            return Optional.empty();
        }
        int uploadResultAt = resultToString.indexOf(", mediaUploadResult=");
        if (uploadResultAt < 0) return Optional.empty();
        String head = resultToString.substring(0, uploadResultAt);
        String dedupKey = valueAfter(head, ", dedupKey=");
        Boolean locked = booleanAfter(head, ", inLockedFolder=");
        Boolean priv = booleanAfter(head, ", isLocalPrivateMedia=");
        // Photos 7.67 omits isLocalPrivateMedia; treat private as locked then.
        if (priv == null) priv = locked;
        if (dedupKey == null || dedupKey.isEmpty() || locked == null || priv == null) {
            return Optional.empty();
        }
        // DedupKey wrapper prints as DedupKey{dedupKeyString=<value>}; unwrap if present.
        String prefix = "DedupKey{dedupKeyString=";
        if (dedupKey.startsWith(prefix) && dedupKey.endsWith("}")) {
            dedupKey = dedupKey.substring(prefix.length(), dedupKey.length() - 1);
        }
        if (dedupKey.isEmpty() || dedupKey.length() > 512) return Optional.empty();
        return Optional.of(new PhotosBackupEvent(dedupKey,
                contentUri == null ? "" : contentUri, mediaKeyPresent, locked, priv));
    }

    private static String valueAfter(String text, String marker) {
        int at = text.indexOf(marker);
        if (at < 0) return null;
        int start = at + marker.length();
        int end = text.indexOf(", ", start);
        return end < 0 ? text.substring(start) : text.substring(start, end);
    }

    private static Boolean booleanAfter(String text, String marker) {
        String value = valueAfter(text, marker);
        if ("true".equals(value)) return Boolean.TRUE;
        if ("false".equals(value)) return Boolean.FALSE;
        return null;
    }

    /**
     * A clip matches only on its exact local content Uri. The dedup key is
     * content-derived and can collide for identical files, so it is never
     * sufficient on its own.
     */
    public boolean matchesClip(String clipContentUri) {
        return clipContentUri != null && !clipContentUri.isEmpty()
                && clipContentUri.equals(contentUri);
    }

    /** Single log line; contains no media key and no recipient data. */
    public String logLine() {
        return "BeatDrop Photos backup finished dedupKey=" + dedupKey
                + " uri=" + (contentUri.isEmpty() ? "none" : contentUri)
                + " mediaKeyPresent=" + mediaKeyPresent
                + " lockedFolder=" + inLockedFolder
                + " localPrivate=" + localPrivateMedia;
    }
}
