package com.alroy.beatdrop;
import java.util.List;

public final class CameraEventPolicyTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        String pkg = CameraEventPolicy.CAMERA;
        check(CameraEventPolicy.allowed(pkg, "android.intent.action.MAIN", false));
        check(CameraEventPolicy.allowed(pkg, "android.media.action.VIDEO_CAMERA", false));
        check(CameraEventPolicy.allowed(pkg, "android.media.action.STILL_IMAGE_CAMERA", false));
        check(!CameraEventPolicy.allowed(pkg, "android.media.action.IMAGE_CAPTURE", false));
        check(!CameraEventPolicy.allowed(pkg, "android.media.action.VIDEO_CAPTURE", false));
        check(!CameraEventPolicy.allowed(pkg, "android.media.action.STILL_IMAGE_CAMERA_SECURE", false));
        check(!CameraEventPolicy.allowed(pkg, "android.intent.action.MAIN", true));
        check(!CameraEventPolicy.allowed("com.google.android.apps.photos", null, false));
        var screen = new CameraEventPolicy.Area(0, 24, 360, 800);
        var first = CameraEventPolicy.position(screen, 80, 48, 8, List.of());
        check(first != null && first.left() > 180 && first.top() >= 24);
        var second = CameraEventPolicy.position(screen, 80, 48, 8, List.of(first));
        check(second != null && !first.overlaps(second));
        check(CameraEventPolicy.position(screen, 80, 48, 8, List.of(screen)) == null);
        check(CameraEventPolicy.position(new CameraEventPolicy.Area(0,0,90,60),80,48,8,List.of()) == null);
        var landscape = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                80,48,8,List.of(new CameraEventPolicy.Area(690,0,800,360)));
        check(landscape != null && landscape.left() >= 30 && landscape.right() < 690);
        System.out.println("PASS: 13 camera scope, secure-launch and placement assertions");
    }
}
