package com.alroy.beatdrop;

import java.util.List;

/** Exact camera scope, explicit mode state and mirrored bottom-bar placement. */
public final class CameraEventPolicy {
    public static final String CAMERA = "com.google.android.GoogleCamera";
    private CameraEventPolicy() {}
    public static boolean allowed(String pkg, String action, boolean locked) {
        return CAMERA.equals(pkg) && !locked && (action == null
                || "android.intent.action.MAIN".equals(action)
                || "android.media.action.STILL_IMAGE_CAMERA".equals(action)
                || "android.media.action.VIDEO_CAMERA".equals(action));
    }
    public enum Mode { HIDDEN, VIDEO_READY, RECORDING, VIDEO_UNCERTAIN }
    public static Mode mode(boolean videoSelected, boolean start, boolean recording, boolean photo) {
        if (recording) return Mode.RECORDING;
        if (photo) return Mode.HIDDEN;
        if (start) return Mode.VIDEO_READY;
        return videoSelected ? Mode.VIDEO_UNCERTAIN : Mode.HIDDEN;
    }
    public record Area(int left, int top, int right, int bottom) {
        public boolean overlaps(Area other) {
            return left < other.right && right > other.left
                    && top < other.bottom && bottom > other.top;
        }
        public boolean contains(Area other) {
            return left <= other.left && top <= other.top
                    && right >= other.right && bottom >= other.bottom;
        }
    }
    public static Area mirror(Area host, Area usable, Area settings, List<Area> controls) {
        if (settings == null || !usable.contains(settings)
                || settings.right <= settings.left || settings.bottom <= settings.top
                || settings.left < (host.left + host.right) / 2
                || settings.top < host.top + (host.bottom-host.top)*3/4) return null;
        int axis = host.left + host.right;
        Area result = new Area(axis-settings.right, settings.top, axis-settings.left, settings.bottom);
        if (!usable.contains(result) || result.overlaps(settings)
                || controls.stream().anyMatch(result::overlaps)) return null;
        return result;
    }
}
