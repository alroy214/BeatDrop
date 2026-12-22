package com.alroy.beatdrop;

import android.app.PendingIntent;
import android.content.ContentProvider;
import android.content.ContentUris;
import android.provider.MediaStore;
import java.util.concurrent.atomic.AtomicBoolean;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;

/** Narrow, user-enrolled local Camera integration. No exported service, media data, or CRUD.
 * Caller identity is checked against the user's enrolled installed process. It is not proof of a physical tap.
 * Android itself still decides whether the visible sender may start a foreground service. */
public final class CameraEventBroker extends ContentProvider {
    static final String START_ACTION = "com.alroy.beatdrop.CAMERA_EVENT_TOKEN";
    static final String TOKEN = "camera_event_ticket";
    enum Mode { PERSISTENT, ONE_VIDEO, STOP }
    record Request(Mode mode, String generation, List<String> baseline) {}
    private static final CameraEventLease<Request> LEASE = new CameraEventLease<>();
    private static final AtomicBoolean ISSUING = new AtomicBoolean();
    private static volatile long lastIssueAt = -2000;
    private static volatile String cameraGeneration;
    private static volatile String cameraConsent;
    private static volatile CameraSingleVideo temporary;
    private static volatile boolean singleRequested;
    private static volatile String lastResult = "";
    private static volatile PendingIntent latestToken;

    @Override public boolean onCreate() { return true; }
    private static Bundle denied() { Bundle b = new Bundle(); b.putBoolean("enabled", false); return b; }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        if (c == null || arg != null) return denied();
        try {
            if (!CameraEnrollment.callerAllowed(c, getCallingPackage(), Binder.getCallingUid()))
                return denied();
        } catch (RuntimeException denied) { return denied(); }
        // Only after authenticating the caller, perform app-owned operations as BeatDrop.
        long identity = Binder.clearCallingIdentity();
        try {
            if (!CameraEnrollment.ready(c)) return denied();
            if ("status".equals(method) && extras == null) return status(c);
            if (!("start".equals(method) || "single".equals(method) || "stop".equals(method))) return denied();
            if ("stop".equals(method) ? extras == null || extras.size() != 1
                    || !extras.containsKey("generation") : extras != null) return denied();
            String stopped = "stop".equals(method) ? extras.getString("generation") : null;
            Mode mode = "stop".equals(method) ? Mode.STOP : "single".equals(method) ? Mode.ONE_VIDEO : Mode.PERSISTENT;
            return issue(c, mode, stopped);
        } catch (RuntimeException unavailable) { return denied(); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    private static Bundle issue(Context c, Mode mode, String generation) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastIssueAt < 1000 || !LEASE.available(now) || !ISSUING.compareAndSet(false, true))
            return status(c);
        try {
            lastIssueAt = now;
            return issueClaimed(c, mode, generation);
        } finally { ISSUING.set(false); }
    }

    private static List<String> readBaselineIds(Context c) {
        Uri base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        List<String> ids = new ArrayList<>();
        try (Cursor rows = c.getContentResolver().query(base, new String[]{"_id"}, null, null, null)) {
            if (rows == null) throw new IllegalStateException("Video list unavailable");
            while (rows.moveToNext()) {
                if (ids.size() >= 50_000) throw new IllegalStateException("Event baseline too large");
                ids.add(ContentUris.withAppendedId(base, rows.getLong(0)).toString());
            }
        }
        return List.copyOf(ids);
    }

    private static Bundle issueClaimed(Context c, Mode mode, String generation) {
        EventStore events = new EventStore(c);
        String consent = CameraEnrollment.enrollment(c);
        if (consent == null || !CameraEnrollment.ready(c)) return denied();
        List<String> baseline = List.of();
        if (mode == Mode.STOP) {
            if (!CameraEventLease.ownsStop(generation, events.generation(), cameraGeneration, events.active())) return status(c);
        } else {
            if (events.requested()) return status(c);
            if (mode == Mode.ONE_VIDEO && android.os.Build.VERSION.SDK_INT < 30) {
                lastResult = "unavailable"; return status(c);
            }
            baseline = readBaselineIds(c);
        }
        if (!consent.equals(CameraEnrollment.enrollment(c)) || !CameraEnrollment.ready(c)) return denied();
        if (mode != Mode.STOP && events.requested()) return status(c);
        if (mode == Mode.STOP && !CameraEventLease.ownsStop(generation, events.generation(), cameraGeneration, events.active())) return status(c);
        String id = UUID.randomUUID().toString();
        if (!LEASE.issue(id, consent, SystemClock.elapsedRealtime(), new Request(mode, generation, baseline)))
            return status(c);
        try {
            Intent intent = new Intent(c, EventMonitorService.class).setAction(START_ACTION)
                    .setData(Uri.parse("beatdrop:camera-action/" + id)).putExtra(TOKEN, id);
            PendingIntent prior = latestToken;
            if (prior != null) prior.cancel();
            PendingIntent token = PendingIntent.getForegroundService(c, 0, intent,
                    PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            latestToken = token;
            Bundle result = status(c);
            result.putParcelable("token", token);
            return result;
        } catch (RuntimeException error) {
            LEASE.clear();
            return status(c);
        }
    }

    static Request redeem(Context c, String id) {
        latestToken = null;
        String consent = CameraEnrollment.enrollment(c);
        Request request = LEASE.claim(id, consent, SystemClock.elapsedRealtime());
        return CameraEnrollment.ready(c) ? request : null;
    }
    static void started(Context c, String generation, Request request) {
        cameraConsent = CameraEnrollment.enrollment(c);
        cameraGeneration = generation;
        singleRequested = request.mode() == Mode.ONE_VIDEO;
        temporary = null;
        lastResult = "";
    }
    static boolean isSingle(String generation) {
        return isCameraGeneration(generation) && singleRequested;
    }
    // Capture the boundary only after successful platform foreground promotion/observer setup;
    // never guess attribution for an already-existing clip from before activation.
    static boolean activateSingle(Context c, String generation) {
        if (!isSingle(generation)) return true;
        if (temporary != null) return true;
        temporary = CameraSingleVideo.snapshot(c);
        return temporary != null;
    }
    static CameraSingleVideo temporary(String generation) {
        return generation != null && generation.equals(cameraGeneration) ? temporary : null;
    }
    static boolean cameraSessionAllowed(Context c, String generation) {
        return !isCameraGeneration(generation) || (cameraConsent != null
                && cameraConsent.equals(CameraEnrollment.enrollment(c)) && CameraEnrollment.ready(c));
    }
    static boolean isCameraGeneration(String generation) {
        return generation != null && generation.equals(cameraGeneration);
    }
    static void completed(String generation, String outcome) {
        if (!isCameraGeneration(generation)) return;
        temporary = null;
        singleRequested = false;
        cameraGeneration = null;
        cameraConsent = null;
        lastResult = outcome;
    }
    static void consentRevoked(Context c) {
        LEASE.clear();
        PendingIntent pending = latestToken;
        latestToken = null;
        if (pending != null) pending.cancel();
        EventStore events = new EventStore(c);
        String generation = cameraGeneration;
        if (events.stopIfGeneration(generation)) {
            completed(generation, "stopped");
            c.stopService(new Intent(c, EventMonitorService.class));
            EventTileService.refresh(c);
        }
    }
    private static Bundle status(Context c) {
        EventStore events = new EventStore(c);
        String gen = events.generation();
        Bundle b = new Bundle();
        b.putBoolean("enabled", true);
        // Never expose or authorize a stop of a separately confirmed first-party event.
        boolean own = isCameraGeneration(gen);
        b.putString("generation", own ? gen : null);
        b.putString("mode", events.active() ? !own ? "busy" : isSingle(gen) ? "single" : "active"
                : events.requested() ? "pending" : "off");
        b.putString("result", lastResult);
        return b;
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new SecurityException("No data access"); }
    @Override public Uri insert(Uri u, ContentValues v) { throw new SecurityException("No data access"); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new SecurityException("No data access"); }
    @Override public int delete(Uri u, String s, String[] a) { throw new SecurityException("No data access"); }
    @Override public String getType(Uri u) { return null; }
}
