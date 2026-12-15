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
}
