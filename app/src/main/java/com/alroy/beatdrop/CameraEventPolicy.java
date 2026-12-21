package com.alroy.beatdrop;

import java.util.List;

/** Exact camera scope and deterministic placement, independent of Android UI. */
public final class CameraEventPolicy {
    public static final String CAMERA = "com.google.android.GoogleCamera";
    public static final String CAMERA_GO = "com.google.android.apps.cameralite";
    static final String BROKER_SUFFIX = ".camera-event";
    static final String ISSUE_START = "issue-camera-event-start";
    static final String START_COMMAND = "camera-event-start-command";
    private CameraEventPolicy() {}
    public static boolean supportsModule(String pkg, String owner) {
        return CAMERA.equals(pkg) || (CAMERA_GO.equals(pkg) && "com.alroy.beatdrop.preview".equals(owner));
    }
    // The stable broker trusts only the platform-installed Pixel Camera as
    // sole owner of its UID, with the module loaded and the device unlocked.
    // Camera Go / Preview keep their separate local START receiver path.
    static boolean isTrustedBrokerCaller(String owner, String callingPackage,
            String[] packagesForUid, boolean platformInstalled, boolean moduleLoaded,
            boolean locked) {
        return "com.alroy.beatdrop".equals(owner) && CAMERA.equals(callingPackage)
                && packagesForUid != null && packagesForUid.length == 1
                && CAMERA.equals(packagesForUid[0]) && platformInstalled && moduleLoaded
                && !locked;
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
        // Keep one slot between the outer-left and centered controls. Use only the
        // inset viewport and existing collision checks; never probe for host controls.
        int fixedLeft = usable.left + (usable.right - usable.left) / 4 - width / 2;
        int fixedTop = usable.bottom - height - 2 * gap - height / 2;
        if (fixedLeft < usable.left + gap || fixedLeft + width > usable.right - gap
                || fixedTop < usable.top + gap || fixedTop + height > usable.bottom - gap)
            return null;
        Area candidate = new Area(fixedLeft, fixedTop, fixedLeft + width, fixedTop + height);
        Area padded = new Area(fixedLeft-gap, fixedTop-gap, candidate.right+gap, candidate.bottom+gap);
        return controls.stream().noneMatch(padded::overlaps) ? candidate : null;
    }
}
