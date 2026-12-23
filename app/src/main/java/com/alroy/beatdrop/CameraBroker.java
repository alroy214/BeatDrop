package com.alroy.beatdrop;

import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.util.Log;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Caller trust and gesture application for the camera event broker,
 * shared by every transport (provider call, bound service, and the
 * legacy no-display broker activity the button no longer uses).
 */
final class CameraBroker {
    private CameraBroker() {}

    /** Resulting mode, whether the gesture applied, and the start command. */
    static final class Result {
        final EventMode mode;
        final boolean applied;
        // One-use foreground-service start for a non-OFF target, to be
        // sent by whoever is visible: the camera window for the Binder
        // transports (a background BeatDrop process may not start a
        // foreground service), the broker activity itself for the legacy
        // activity transport. Null when stopping or rejected.
        final PendingIntent start;
        Result(EventMode mode, boolean applied, PendingIntent start) {
            this.mode = mode;
            this.applied = applied;
            this.start = start;
        }
    }

    /**
     * Verify the calling camera and apply one gesture: short tap toggles
     * one-video mode (or stops), long press starts a persistent event.
     * Runs on the main thread, where start issuance and the event store
     * are serialized with the rest of the app; Binder transports arrive
     * on binder threads and hop over. Never launches an activity.
     */
    static Result applyGesture(Context context, String caller, int uid,
            EventMode.Gesture gesture) {
        if (Looper.myLooper() == Looper.getMainLooper())
            return applyOnMain(context, caller, uid, gesture);
        FutureTask<Result> task =
                new FutureTask<>(() -> applyOnMain(context, caller, uid, gesture));
        if (!new Handler(Looper.getMainLooper()).post(task))
            return new Result(new EventStore(context).mode(), false, null);
        try {
            return task.get(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(false);
        } catch (ExecutionException | TimeoutException e) {
            task.cancel(false);
        }
        return new Result(new EventStore(context).mode(), false, null);
    }

    private static Result applyOnMain(Context context, String caller, int uid,
            EventMode.Gesture gesture) {
        EventStore events = new EventStore(context);
        if (caller == null || !trustedCaller(context, caller, uid)
                || !unlocked(context))
            return new Result(events.mode(), false, null);
        EventMode target = EventMode.next(events.mode(), gesture);
        if (target == EventMode.OFF) {
            events.stop();
            context.stopService(new Intent(context, EventMonitorService.class));
            EventControl.refreshSurfaces(context);
            return new Result(EventMode.OFF, true, null);
        }
        PendingIntent start =
                EventStartCapability.issueForLocalStartRequest(context, target);
        return start == null
                ? new Result(events.mode(), false, null)
                : new Result(target, true, start);
    }

    static boolean trustedCaller(Context context, String caller, int uid) {
        if (!CameraEventPolicy.CAMERA.equals(caller)
                && !CameraEventPolicy.CAMERA_GO.equals(caller)) return false;
        PackageManager pm = context.getPackageManager();
        try {
            ApplicationInfo camera = pm.getApplicationInfo(caller, 0);
            // Name alone is forgeable on a device without the OEM Camera.
            // Admit only the beneficiary installed by the platform or its
            // system-verified update, and never a shared calling UID.
            int system = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
            Log.i("BeatDropCamera", "BROKER_TRUST caller=" + caller + " uid=" + uid
                    + " cameraUid=" + camera.uid
                    + " packages=" + java.util.Arrays.toString(pm.getPackagesForUid(uid))
                    + " system=" + ((camera.flags & system) != 0)
                    + " googleSigned=" + googleSigned(pm, caller)
                    + " moduleLoaded=" + XposedStatus.isModuleLoaded()
                    + " unlocked=" + unlocked(context)
                    + " owner=" + context.getPackageName());
            return camera.uid == uid && CameraEventPolicy.isTrustedBrokerCaller(
                    context.getPackageName(), caller,
                    pm.getPackagesForUid(uid), (camera.flags & system) != 0,
                    googleSigned(pm, caller),
                    XposedStatus.isModuleLoaded(), !unlocked(context));
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return false;
        }
    }

    // Camera Go is not always platform-installed, so its identity is the
    // Google signing certificate, verified against every current signer.
    private static boolean googleSigned(PackageManager pm, String caller) {
        try {
            Signature[] signers;
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                PackageInfo info = pm.getPackageInfo(caller,
                        PackageManager.GET_SIGNING_CERTIFICATES);
                if (info.signingInfo == null) return false;
                signers = info.signingInfo.getApkContentsSigners();
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo info = pm.getPackageInfo(caller,
                        PackageManager.GET_SIGNATURES);
                signers = info.signatures;
            }
            if (signers == null || signers.length != 1) return false;
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(signers[0].toByteArray());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format("%02x", b));
            return CameraEventPolicy.isGoogleCertificate(hex.toString());
        } catch (PackageManager.NameNotFoundException | SecurityException
                | NoSuchAlgorithmException e) {
            return false;
        }
    }

    static boolean unlocked(Context context) {
        KeyguardManager manager = context.getSystemService(KeyguardManager.class);
        return manager != null && !manager.isKeyguardLocked();
    }
}
