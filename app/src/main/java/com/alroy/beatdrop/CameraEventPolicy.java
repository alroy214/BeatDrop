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
        int left = usable.left + gap, fixedRight = usable.right - gap - width;
        int top = usable.top + gap;
        if (fixedRight < left || usable.bottom - usable.top < height + 2 * gap) return null;
        // The existing preferred upper-right placement is the sole reserved slot.
        // A collision hides the entry, rather than relocating it over another part of the camera.
        int fixedTop = Math.max(top, usable.top + (usable.bottom - usable.top) / 4);
        Area candidate = new Area(fixedRight, fixedTop, fixedRight + width, fixedTop + height);
        if (candidate.bottom > usable.bottom - gap) return null;
        Area padded = new Area(fixedRight-gap, fixedTop-gap, candidate.right+gap, candidate.bottom+gap);
        return controls.stream().noneMatch(padded::overlaps) ? candidate : null;
    }
}
