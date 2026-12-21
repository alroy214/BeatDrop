package com.alroy.beatdrop;

import java.util.List;

/** Exact camera scope and deterministic placement, independent of Android UI. */
public final class CameraEventPolicy {
    public static final String CAMERA = "com.google.android.GoogleCamera";
    public static final String CAMERA_GO = "com.google.android.apps.cameralite";
    static final String PREVIEW = "com.alroy.beatdrop.preview";
    private CameraEventPolicy() {}
    public static boolean supportsModule(String pkg, String owner) {
        return CAMERA.equals(pkg) || (CAMERA_GO.equals(pkg) && PREVIEW.equals(owner));
    }
    public static boolean allowed(String pkg, String action, boolean locked) {
        return allowed(pkg, action, locked, null);
    }
    public static boolean allowed(String pkg, String action, boolean locked, String owner) {
        return supportsModule(pkg, owner) && !locked && (action == null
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
        int left = usable.left + gap, right = usable.right - gap - width;
        int top = usable.top + gap, middle = usable.top + (usable.bottom - usable.top - height) / 2;
        if (right < left || usable.bottom - usable.top < height + 2 * gap) return null;
        int upper = Math.max(top, usable.top + (usable.bottom - usable.top) / 4);
        for (int y : new int[]{upper, top, middle}) {
            for (int x : new int[]{right, left}) {
                Area candidate = new Area(x, y, x + width, y + height);
                if (candidate.bottom > usable.bottom - gap) continue;
                Area padded = new Area(x-gap, y-gap, x+width+gap, y+height+gap);
                if (controls.stream().noneMatch(padded::overlaps)) return candidate;
            }
        }
        return null;
    }
    public static Area previewPosition(Area usable, int width, int height, int gap, List<Area> controls) {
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
