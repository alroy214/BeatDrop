package com.alroy.beatdrop;

import java.util.List;

/** Exact camera scope and deterministic placement, independent of Android UI. */
public final class CameraEventPolicy {
    public static final String CAMERA = "com.google.android.GoogleCamera";
    private CameraEventPolicy() {}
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
        int fixedLeft = usable.left + gap;
        int fixedTop = usable.bottom - gap - height;
        if (fixedLeft + width > usable.right - gap || fixedTop < usable.top + gap) return null;
        // Reserve one lower-left slot inside the already inset viewport, opposite the
        // intended lower-right Settings position. Never fall back to a floating side slot.
        Area candidate = new Area(fixedLeft, fixedTop, fixedLeft + width, fixedTop + height);
        Area padded = new Area(fixedLeft-gap, fixedTop-gap, candidate.right+gap, candidate.bottom+gap);
        return controls.stream().noneMatch(padded::overlaps) ? candidate : null;
    }
}
