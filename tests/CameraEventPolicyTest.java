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
        var first = CameraEventPolicy.position(screen, 48, 48, 8, List.of());
        check(first.equals(new CameraEventPolicy.Area(8,744,56,792)));
        var second = CameraEventPolicy.position(screen, 48, 48, 8, List.of(first));
        check(second == null);
        check(CameraEventPolicy.position(screen, 48, 48, 8, List.of(screen)) == null);
        check(CameraEventPolicy.position(new CameraEventPolicy.Area(0,0,60,60),48,48,8,List.of()) == null);
        var landscape = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(30,0,95,360)));
        check(landscape == null);
        var landscapeFree = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(690,0,800,360)));
        check(landscapeFree.equals(new CameraEventPolicy.Area(38,304,86,352)));
        check(CameraEventPolicy.position(screen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(56,744,64,792))) == null);
        check(CameraEventPolicy.position(screen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(64,744,72,792))).equals(first));
        System.out.println("PASS: 16 camera scope, secure-launch and placement assertions");
    }
}
