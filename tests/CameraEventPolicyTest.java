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
        String go = CameraEventPolicy.CAMERA_GO;
        check(CameraEventPolicy.supportsModule(pkg, "com.alroy.beatdrop.preview"));
        check(CameraEventPolicy.supportsModule(pkg, "com.alroy.beatdrop"));
        check(CameraEventPolicy.supportsModule(go, "com.alroy.beatdrop.preview"));
        check(!CameraEventPolicy.supportsModule(go, "com.alroy.beatdrop"));
        check(!CameraEventPolicy.supportsModule(go + ".mod", "com.alroy.beatdrop.preview"));
        check(CameraEventPolicy.allowed(go, "android.intent.action.MAIN", false));
        check(CameraEventPolicy.allowed(go, "android.media.action.VIDEO_CAMERA", false));
        check(!CameraEventPolicy.allowed(go, "android.media.action.VIDEO_CAPTURE", false));
        check(!CameraEventPolicy.allowed(go, "android.intent.action.MAIN", true));
        String stable = "com.alroy.beatdrop";
        check(CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg}, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable + ".preview", pkg, new String[]{pkg}, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go}, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, "other", new String[]{pkg}, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg, "other"}, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, null, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg}, false, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg}, true, false, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg}, true, true, true));
        var screen = new CameraEventPolicy.Area(0, 24, 360, 800);
        var first = CameraEventPolicy.position(screen, 48, 48, 8, List.of());
        check(first.equals(new CameraEventPolicy.Area(66,712,114,760)));
        var screenshotLayout = List.of(new CameraEventPolicy.Area(8,712,56,760),
                new CameraEventPolicy.Area(156,712,204,760),
                new CameraEventPolicy.Area(304,712,352,760));
        check(CameraEventPolicy.position(screen, 48, 48, 8, screenshotLayout).equals(first));
        var second = CameraEventPolicy.position(screen, 48, 48, 8, List.of(first));
        check(second == null);
        check(CameraEventPolicy.position(screen, 48, 48, 8, List.of(screen)) == null);
        check(CameraEventPolicy.position(new CameraEventPolicy.Area(0,0,60,60),48,48,8,List.of()) == null);
        var landscape = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(190,250,240,330)));
        check(landscape == null);
        var landscapeFree = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(690,0,800,360)));
        check(landscapeFree.equals(new CameraEventPolicy.Area(198,272,246,320)));
        check(CameraEventPolicy.position(screen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(114,712,122,760))) == null);
        check(CameraEventPolicy.position(screen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(122,712,130,760))).equals(first));
        System.out.println("PASS: Pixel Camera and Camera Go scope, secure-launch and placement assertions");
    }
}
