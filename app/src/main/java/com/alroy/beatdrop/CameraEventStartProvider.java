package com.alroy.beatdrop;

import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** No media or session data is exposed; only the one-use start command. */
public final class CameraEventStartProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    // Android package visibility hides this provider from the camera apps,
    // which cannot declare BeatDrop in their <queries>. A URI grant from
    // BeatDrop itself makes the broker reachable to exactly the two camera
    // packages; the caller trust check in call() is unchanged. Called when
    // the owner opens BeatDrop, which explicit setup already requires.
    static void grantToCameras(Context context) {
        Uri uri = new Uri.Builder().scheme("content")
                .authority(context.getPackageName() + CameraEventPolicy.BROKER_SUFFIX).build();
        int flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
        for (String camera : new String[]{CameraEventPolicy.CAMERA, CameraEventPolicy.CAMERA_GO}) {
            try {
                context.grantUriPermission(camera, uri, flags);
            } catch (SecurityException ignored) {
                // Camera absent: nothing to grant, broker stays unreachable.
            }
        }
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null || !CameraEventPolicy.ISSUE_START.equals(method)
                || arg != null || extras != null || !trusted(context)) {
            Log.i("BeatDropCamera", "BROKER_REJECTED");
            return null;
        }

        // Bind the authorization to this Binder caller before moving to the UI
        // looper. The caller itself sends the command from its visible window.
        FutureTask<PendingIntent> task = new FutureTask<>(() -> unlocked(context)
                ? EventStartCapability.issueForLocalStartRequest(context) : null);
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else if (!new Handler(Looper.getMainLooper()).post(task)) return null;
        try {
            PendingIntent start = task.get(2, TimeUnit.SECONDS);
            if (start == null) {
                Log.i("BeatDropCamera", "BROKER_NOT_READY");
                return null;
            }
            Log.i("BeatDropCamera", "BROKER_ISSUED");
            Bundle out = new Bundle();
            out.putParcelable(CameraEventPolicy.START_COMMAND, start);
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(false);
            return null;
        } catch (ExecutionException | TimeoutException e) {
            task.cancel(false);
            return null;
        }
    }

    private boolean trusted(Context context) {
        return trustedCaller(context, getCallingPackage(), Binder.getCallingUid());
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

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
