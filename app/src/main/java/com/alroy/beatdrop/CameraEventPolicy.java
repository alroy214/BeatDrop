package com.alroy.beatdrop;

import java.util.List;

/** Exact camera scope and deterministic placement, independent of Android UI. */
public final class CameraEventPolicy {
    public static final String CAMERA = "com.google.android.GoogleCamera";
    static final String BROKER_SUFFIX = ".camera-event";
    static final String ISSUE_START = "issue-camera-event-start";
    static final String START_COMMAND = "camera-event-start-command";
    private CameraEventPolicy() {}

    static boolean isTrustedBrokerCaller(String callingPackage, String[] packagesForUid,
            boolean platformInstalled, boolean moduleLoaded, boolean locked) {
        return CAMERA.equals(callingPackage) && packagesForUid != null && packagesForUid.length == 1
                && CAMERA.equals(packagesForUid[0]) && platformInstalled && moduleLoaded && !locked;
    }
    public static boolean allowed(String pkg, String action, boolean locked) {
        return CAMERA.equals(pkg) && !locked && (action == null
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
