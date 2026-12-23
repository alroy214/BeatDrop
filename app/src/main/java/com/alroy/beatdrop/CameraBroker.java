package com.alroy.beatdrop;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.util.Log;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Caller trust for the camera event broker; see CameraEventStartService. */
final class CameraBroker {
    private CameraBroker() {}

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
