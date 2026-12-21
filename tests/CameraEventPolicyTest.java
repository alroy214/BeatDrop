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
        String go = CameraEventPolicy.CAMERA_GO;
        check(CameraEventPolicy.supportsModule(pkg, "com.alroy.beatdrop.preview"));
        check(CameraEventPolicy.supportsModule(pkg, "com.alroy.beatdrop"));
        check(CameraEventPolicy.supportsModule(go, "com.alroy.beatdrop.preview"));
        check(!CameraEventPolicy.supportsModule(go, "com.alroy.beatdrop"));
        check(!CameraEventPolicy.supportsModule(go + ".mod", "com.alroy.beatdrop.preview"));
        check(CameraEventPolicy.allowed(go, "android.intent.action.MAIN", false, "com.alroy.beatdrop.preview"));
        check(CameraEventPolicy.allowed(go, "android.media.action.VIDEO_CAMERA", false, "com.alroy.beatdrop.preview"));
        check(!CameraEventPolicy.allowed(go, "android.media.action.VIDEO_CAPTURE", false, "com.alroy.beatdrop.preview"));
        check(!CameraEventPolicy.allowed(go, "android.intent.action.MAIN", true, "com.alroy.beatdrop.preview"));
        var previewScreen = new CameraEventPolicy.Area(0, 24, 360, 800);
        var previewFirst = CameraEventPolicy.previewPosition(previewScreen, 48, 48, 8, List.of());
        check(previewFirst.equals(new CameraEventPolicy.Area(66,712,114,760)));
        var screenshotLayout = List.of(new CameraEventPolicy.Area(8,712,56,760),
                new CameraEventPolicy.Area(156,712,204,760),
                new CameraEventPolicy.Area(304,712,352,760));
        check(CameraEventPolicy.previewPosition(previewScreen, 48, 48, 8, screenshotLayout).equals(previewFirst));
        var previewSecond = CameraEventPolicy.previewPosition(previewScreen, 48, 48, 8, List.of(previewFirst));
        check(previewSecond == null);
        check(CameraEventPolicy.previewPosition(previewScreen, 48, 48, 8, List.of(screen)) == null);
        check(CameraEventPolicy.previewPosition(new CameraEventPolicy.Area(0,0,60,60),48,48,8,List.of()) == null);
        var previewLandscape = CameraEventPolicy.previewPosition(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(190,250,240,330)));
        check(previewLandscape == null);
        var landscapeFree = CameraEventPolicy.previewPosition(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(690,0,800,360)));
        check(landscapeFree.equals(new CameraEventPolicy.Area(198,272,246,320)));
        check(CameraEventPolicy.previewPosition(previewScreen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(114,712,122,760))) == null);
        check(CameraEventPolicy.previewPosition(previewScreen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(122,712,130,760))).equals(previewFirst));
        check(!CameraEventPolicy.allowed(go, "android.intent.action.MAIN", false, "com.alroy.beatdrop"));
        System.out.println("PASS: 13 camera scope, secure-launch and placement assertions");
    }
}
