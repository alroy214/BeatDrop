package com.alroy.beatdrop;

import java.util.List;

/** Exact camera scope and deterministic placement, independent of Android UI. */
public final class CameraEventPolicy {
    public static final String CAMERA = "com.google.android.GoogleCamera";
    public static final String CAMERA_GO = "com.google.android.apps.cameralite";
    static final String BROKER_SUFFIX = ".camera-event";
    static final String ISSUE_START = "issue-camera-event-start";
    static final String START_COMMAND = "camera-event-start-command";
    static final String ISSUE_START_ACTION = "com.alroy.beatdrop.ISSUE_CAMERA_EVENT_START";
    private CameraEventPolicy() {}
    // Google signing certificates (SHA-256) of the stock Camera Go
    // package, verified on the owner-provided 3.8.482694574_release APK:
    // the original signer and its API 33+ key-rotation successor, both
    // CN=Android, O=Google Inc. Package name alone is forgeable on a
    // device without the original app; the certificate is not.
    static final String GOOGLE_CERT_SHA256 =
            "db49f9966730c4175d2c60f854eb3ae3ae3551de371ed0004254a5ecccf4f498";
    static final String GOOGLE_CERT_SHA256_ROTATED =
            "d101bcb3ffcc37aba66e3809aa19df8ffe7f1401d289e2628c14e1f618e69876";
    public static boolean supportsModule(String pkg, String owner) {
        // Camera Go is equivalent to Pixel Camera for this project, in
        // both Stable and Preview.
        return ("com.alroy.beatdrop".equals(owner)
                || "com.alroy.beatdrop.preview".equals(owner))
                && (CAMERA.equals(pkg) || CAMERA_GO.equals(pkg));
    }
    // The broker trusts only a camera that is sole owner of its UID, with
    // the module loaded and the device unlocked: Pixel Camera installed by
    // the platform, or Camera Go signed by Google. A same-named sideload
    // with any other signer is rejected.
    static boolean isTrustedBrokerCaller(String owner, String callingPackage,
            String[] packagesForUid, boolean platformInstalled, boolean googleSigned,
            boolean moduleLoaded, boolean locked) {
        boolean camera = (CAMERA.equals(callingPackage) && platformInstalled)
                || (CAMERA_GO.equals(callingPackage) && googleSigned);
        return ("com.alroy.beatdrop".equals(owner)
                || "com.alroy.beatdrop.preview".equals(owner)) && camera
                && packagesForUid != null && packagesForUid.length == 1
                && callingPackage.equals(packagesForUid[0]) && moduleLoaded && !locked;
    }
    static boolean isGoogleCertificate(String sha256Hex) {
        return GOOGLE_CERT_SHA256.equals(sha256Hex)
                || GOOGLE_CERT_SHA256_ROTATED.equals(sha256Hex);
    }
    public static boolean allowed(String pkg, String action, boolean locked) {
        return (CAMERA.equals(pkg) || CAMERA_GO.equals(pkg)) && !locked && (action == null
                || "android.intent.action.MAIN".equals(action)
                || "android.media.action.STILL_IMAGE_CAMERA".equals(action)
                || "android.media.action.VIDEO_CAMERA".equals(action));
    }
    public record Area(int left, int top, int right, int bottom) {
        public boolean overlaps(Area other) {
            return left < other.right && right > other.left
                    && top < other.bottom && bottom > other.top;
        }
    }
    public static Area position(Area usable, int width, int height, int gap, List<Area> controls) {
        return position(usable, width, height, gap, controls, CAMERA);
    }
    public static Area position(Area usable, int width, int height, int gap, List<Area> controls,
            String pkg) {
        // Keep one slot between the outer-left and centered controls. Use only the
        // inset viewport and existing collision checks; never probe for host controls.
        // Camera Go's bottom rows (switch/shutter/gallery over mode tabs) leave no
        // such slot: its free column is the left edge above the switch control, so
        // the same button sits there instead, under the same collision checks.
        int fixedLeft = CAMERA_GO.equals(pkg) ? usable.left + gap
                : usable.left + (usable.right - usable.left) / 4 - width / 2;
        int fixedTop = CAMERA_GO.equals(pkg) ? usable.bottom - 7 * height / 2 - gap
                : usable.bottom - height - 2 * gap - height / 2;
        if (fixedLeft < usable.left + gap || fixedLeft + width > usable.right - gap
                || fixedTop < usable.top + gap || fixedTop + height > usable.bottom - gap)
            return null;
        Area candidate = new Area(fixedLeft, fixedTop, fixedLeft + width, fixedTop + height);
        Area padded = new Area(fixedLeft-gap, fixedTop-gap, candidate.right+gap, candidate.bottom+gap);
        return controls.stream().noneMatch(padded::overlaps) ? candidate : null;
    }
}
