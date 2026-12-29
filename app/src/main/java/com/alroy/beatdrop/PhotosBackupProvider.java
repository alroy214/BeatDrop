package com.alroy.beatdrop;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Receives backup-finished / share-link signals from the BeatDrop hook running
 * inside Google Photos. Only the Photos package may call it (same trust model
 * as {@link CameraEventProvider}); a captured link is attached to the exact
 * clip when known, otherwise only when a single video is waiting in Queue.
 */
public final class PhotosBackupProvider extends ContentProvider {
    public static final String PHOTOS_PACKAGE = "com.google.android.apps.photos";
    public static final String METHOD_BACKUP_FINISHED = "backupFinished";
    public static final String METHOD_LINK_CAPTURED = "linkCaptured";
    public static final String EXTRA_CLIP_URI = "clip_uri";
    public static final String EXTRA_LINK = "photos_link";
    static final String PREFS = "photos_backup";
    static final String KEY_LAST_BACKUP_AT = "last_backup_at";
    static final String KEY_BACKUP_CLIP_PREFIX = "backup_clip_";

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null || !PHOTOS_PACKAGE.equals(getCallingPackage())) return null;
        if (!METHOD_BACKUP_FINISHED.equals(method) && !METHOD_LINK_CAPTURED.equals(method)) {
            return null;
        }
        String clip = extras == null ? null : extras.getString(EXTRA_CLIP_URI);
        String link = extras == null ? null : extras.getString(EXTRA_LINK);
        long now = System.currentTimeMillis();
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_BACKUP_AT, now)
                .putLong(KEY_BACKUP_CLIP_PREFIX + (clip == null ? "unknown" : clip), now)
                .apply();
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        if (link == null || link.trim().isEmpty()) return result;
        String canonical = PhotosLink.validate(link);
        if (canonical == null) { result.putBoolean("ok", false); return result; }
        DeliveryStore store = new DeliveryStore(context);
        List<DeliveryRequest.Item> items = store.read();
        String target = clip;
        if (target == null) {
            Set<String> waiting = new LinkedHashSet<>();
            for (DeliveryRequest.Item item : items) {
                if (item.state() == DeliveryRequest.State.PENDING_LINK
                        && (item.link() == null || item.link().isEmpty())) {
                    waiting.add(item.video());
                }
            }
            if (waiting.size() == 1) target = waiting.iterator().next();
        }
        if (target == null) {
            // Ambiguous: keep the link for the Queue paste/QR path, never guess.
            context.getSharedPreferences("beatdrop", Context.MODE_PRIVATE).edit()
                    .putString("photos_link", canonical).apply();
            result.putBoolean("associated", false);
            return result;
        }
        List<DeliveryRequest.Item> updated =
                DeliveryRequest.associatePendingForVideo(items, target, canonical);
        store.replaceAll(new ArrayList<>(updated));
        result.putBoolean("associated", !updated.equals(items));
        return result;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        return null;
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
