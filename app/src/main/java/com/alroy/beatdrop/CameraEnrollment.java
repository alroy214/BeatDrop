package com.alroy.beatdrop;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Process;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.button.MaterialButton;
import java.security.MessageDigest;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import android.util.AtomicFile;
import java.util.UUID;

/** Explicit, revocable user trust in the installed local Camera integration.
 * The host signature identifies an enrolled process, not a vendor-endorsed hook or a proven tap. */
final class CameraEnrollment {
    static final String CAMERA = "com.google.android.GoogleCamera";
    private static final String PREF = "camera_event_enrollment_v1";
    private static volatile boolean revokedInProcess;
    record Identity(int uid, String signer) {}
    private CameraEnrollment() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }
    static Identity installed(Context c) {
        if (Build.VERSION.SDK_INT < 28) return null;
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(CAMERA,
                    PackageManager.GET_SIGNING_CERTIFICATES);
            if (info.applicationInfo == null || (info.applicationInfo.flags
                    & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0
                    || info.signingInfo == null
                    || info.signingInfo.hasMultipleSigners()) return null;
            Signature[] current = info.signingInfo.getApkContentsSigners();
            if (current == null || current.length != 1) return null;
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(current[0].toByteArray());
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return new Identity(info.applicationInfo.uid, hex.toString());
        } catch (Exception unavailable) { return null; }
    }
    // Consent must be present in BOTH private durable stores. Revocation removes the marker
    // first; failure of one store alone cannot re-enable enrollment after process restart.
    private static AtomicFile marker(Context c) {
        return new AtomicFile(new File(c.getFilesDir(), "camera_event_consent"));
    }
    private static boolean markerMatches(Context c, String consent) {
        if (consent == null) return false;
        try (FileInputStream input = marker(c).openRead()) {
            byte[] raw = new byte[128];
            int n = 0;
            while (n < raw.length) { int count = input.read(raw, n, raw.length - n); if (count < 0) break; n += count; }
            return consent.equals(new String(raw, 0, n, StandardCharsets.UTF_8));
        } catch (Exception unavailable) { return false; }
    }
    private static boolean saveMarker(Context c, String token) {
        AtomicFile file = marker(c);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(token.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
            file.finishWrite(out);
            return markerMatches(c, token);
        } catch (Exception e) {
            if (out != null) file.failWrite(out);
            return false;
        }
    }
    static String enrollment(Context c) {
        Identity id = installed(c);
        SharedPreferences p = prefs(c);
        if (revokedInProcess || id == null || p.getInt("uid", -1) != id.uid()
                || !id.signer().equals(p.getString("signer", ""))) return null;
        String token = p.getString("consent", null);
        return markerMatches(c, token) ? token : null;
    }
    static boolean callerAllowed(Context c, String callingPackage, int callingUid) {
        Identity id = installed(c);
        if (id == null) return false;
        String[] packages = c.getPackageManager().getPackagesForUid(callingUid);
        return CameraEventLease.allowedCaller(CAMERA, callingPackage, callingUid, id.uid(),
                Process.myUid(), enrollment(c) != null, packages);
    }
    static boolean ready(Context c) {
        KeyguardManager keyguard = c.getSystemService(KeyguardManager.class);
        return keyguard != null && !keyguard.isKeyguardLocked()
                && c.checkSelfPermission(Build.VERSION.SDK_INT >= 33
                    ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED
                && EventMonitorService.notificationsAvailable(c);
    }
    /** The Videos switch is itself the explicit, informed enrollment action. */
    private static boolean enroll(Activity a) {
        Identity offered = installed(a);
        if (offered == null) return false;
        Identity current = installed(a);
        String token = UUID.randomUUID().toString();
        if (!offered.equals(current) || !prefs(a).edit().putBoolean("asked", true)
                .putInt("uid", current.uid()).putString("signer", current.signer())
                .putString("consent", token).commit() || !saveMarker(a, token)) {
            revoke(a);
            return false;
        }
        revokedInProcess = false;
        if (enrollment(a) == null) { revoke(a); return false; }
        return true;
    }

    private static boolean fullVideoAccess(Context c) {
        return c.checkSelfPermission(Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    static final class Control extends LinearLayout {
        private final Activity activity;
        private final MaterialSwitch enabled;
        private final MaterialButton action;
        private final MaterialButton cameraSettings;
        private final TextView status;
        private final Runnable videoAccess;
        private boolean rendering;

        Control(Activity activity, Runnable videoAccess) {
            super(activity);
            this.activity = activity;
            this.videoAccess = videoAccess;
            setOrientation(VERTICAL);
            enabled = new MaterialSwitch(activity);
            enabled.setText(R.string.camera_event_switch);
            enabled.setTextSize(14);
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(VERTICAL);
            int pad = Math.round(8 * getResources().getDisplayMetrics().density);
            content.setPaddingRelative(pad, 0, pad, pad);
            com.google.android.material.card.MaterialCardView card = new com.google.android.material.card.MaterialCardView(activity);
            card.addView(content, new android.widget.FrameLayout.LayoutParams(-1, -2));
            addView(card, new LayoutParams(-1, -2));
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.addView(enabled, new LayoutParams(0, -2, 1));
            cameraSettings = new MaterialButton(activity, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            cameraSettings.setAllCaps(false);
            cameraSettings.setTextSize(12);
            cameraSettings.setText(R.string.camera_event_camera_settings);
            cameraSettings.setOnClickListener(v -> {
                if (!XposedStatus.isModuleLoaded() || installed(activity) == null) return;
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.camera_event_refresh_title)
                        .setMessage(R.string.camera_event_refresh_message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.camera_event_camera_settings, (dialog, which) -> {
                            if (!XposedStatus.isModuleLoaded() || installed(activity) == null) return;
                            try {
                                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + CAMERA)));
                            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                                android.widget.Toast.makeText(activity, R.string.camera_event_camera_unavailable,
                                        android.widget.Toast.LENGTH_SHORT).show();
                            }
                        }).show();
            });
            row.addView(cameraSettings, new LayoutParams(-2, -2));
            content.addView(row, new LayoutParams(-1, -2));
            status = new TextView(activity);
            status.setTextSize(12);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            content.addView(status, new LayoutParams(-1, -2));
            action = new MaterialButton(activity, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            action.setAllCaps(false);
            action.setTextSize(12);
            content.addView(action, new LayoutParams(-1, -2));
            enabled.setOnCheckedChangeListener((button, checked) -> {
                if (rendering || !XposedStatus.isModuleLoaded() || installed(activity) == null) return;
                boolean success = checked ? enroll(activity) : revoke(activity);
                refresh();
                if (!success) android.widget.Toast.makeText(activity,
                        R.string.camera_event_unavailable, android.widget.Toast.LENGTH_SHORT).show();
            });
            refresh();
        }

        void refresh() {
            rendering = true;
            boolean supported = installed(activity) != null;
            boolean integrationActive = XposedStatus.isModuleLoaded();
            setVisibility(supported && integrationActive ? VISIBLE : GONE);
            boolean consent = enrollment(activity) != null;
            boolean stored = !revokedInProcess && markerMatches(activity, prefs(activity).getString("consent", null));
            enabled.setEnabled(supported && integrationActive);
            cameraSettings.setEnabled(supported && integrationActive);
            enabled.setChecked(stored);
            rendering = false;
            action.setVisibility(GONE);
            action.setOnClickListener(null);
            status.setVisibility(VISIBLE);
            if (!supported) status.setText(R.string.camera_event_camera_unavailable);
            else if (stored && !consent) status.setText(R.string.camera_event_connection_unavailable);
            else if (!consent) status.setText(R.string.camera_event_switch_scope);
            else if (!fullVideoAccess(activity)) {
                status.setVisibility(GONE);
                action.setText(R.string.camera_event_allow_videos);
                action.setVisibility(VISIBLE);
                action.setOnClickListener(v -> videoAccess.run());
            } else if (!EventMonitorService.notificationsAvailable(activity)) {
                status.setVisibility(GONE);
                action.setText(R.string.enable_monitor);
                action.setVisibility(VISIBLE);
                action.setOnClickListener(v -> {
                    if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                        activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 781);
                    } else {
                        activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
                    }
                });
            } else if (!ready(activity)) status.setText(R.string.camera_event_camera_unavailable);
            else if (!XposedStatus.isModuleLoaded()) status.setText(R.string.camera_event_connection_unavailable);
            else status.setText(R.string.camera_event_connection_unverified);
        }
    }
    static boolean revoke(Context c) {
        revokedInProcess = true;
        AtomicFile file = marker(c);
        File base = file.getBaseFile();
        file.delete();
        // Never treat a read error as proof that a durable authorization disappeared.
        boolean markerRemoved = !base.exists() && !new File(base + ".bak").exists()
                && !new File(base + ".new").exists();
        boolean saved = prefs(c).edit().remove("uid").remove("signer").remove("consent").commit();
        CameraEventBroker.consentRevoked(c);
        return markerRemoved || saved;
    }
}
