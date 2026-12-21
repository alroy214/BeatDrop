package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Local, user-approved package + current single-certificate pin. No imported or registry-wide pins. */
final class CameraStartApproval {
    private static final String STORE = "approved_preview_camera_start";
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private CameraStartApproval() {}

    static boolean available(Context c) {
        return Build.VERSION.SDK_INT >= 34 && CameraEventPolicy.PREVIEW.equals(c.getPackageName());
    }

    private record Installed(int uid, String signer) {}

    private static Installed installed(Context c, String pkg) {
        if (Build.VERSION.SDK_INT < 34 || !available(c) || !CameraStartTrust.eligible(pkg)) return null;
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(pkg,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            if (!pkg.equals(info.packageName) || info.applicationInfo == null
                    || !info.applicationInfo.enabled || info.signingInfo == null) return null;
            Signature[] signatures = info.signingInfo.getApkContentsSigners();
            if (signatures == null || signatures.length != 1) return null;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
            char[] encoded = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                encoded[2 * i] = HEX[(digest[i] & 0xff) >>> 4];
                encoded[2 * i + 1] = HEX[digest[i] & 0xf];
            }
            return new Installed(info.applicationInfo.uid, new String(encoded));
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException | SecurityException e) {
            return null;
        }
    }

    private static SharedPreferences store(Context c) {
        return c.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    static String installedSigner(Context c, String pkg) {
        Installed installed = installed(c, pkg);
        return installed == null ? null : installed.signer();
    }

    static boolean hasApproval(Context c, String pkg) {
        return available(c) && CameraStartTrust.eligible(pkg) && store(c).contains(pkg);
    }

    /** Called only by the visible approval dialog. Package replacement during the dialog fails closed. */
    static boolean approve(Context c, String pkg, String reviewedSigner) {
        if (reviewedSigner == null || !reviewedSigner.equals(installedSigner(c, pkg))) return false;
        store(c).edit().putString(pkg, reviewedSigner).apply();
        return true;
    }

    static void revoke(Context c, String pkg) {
        if (!available(c) || !CameraStartTrust.eligible(pkg)) return;
        store(c).edit().remove(pkg).apply();
        EventStartCapability.TICKETS.invalidate();
    }

    static boolean allows(Context c, String senderPkg, int senderUid) {
        if (!available(c) || !CameraStartTrust.eligible(senderPkg) || senderUid < 0) return false;
        Installed latest = installed(c, senderPkg);
        if (latest == null || latest.uid() != senderUid) return false;
        return CameraStartTrust.accepts(c.getPackageName(), senderPkg, senderUid, latest.uid(),
                store(c).getString(senderPkg, null), latest.signer());
    }
}
