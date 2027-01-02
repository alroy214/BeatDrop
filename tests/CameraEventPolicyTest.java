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
        check(CameraEventPolicy.supportsModule(go, "com.alroy.beatdrop"));
        check(!CameraEventPolicy.supportsModule(go + ".mod", "com.alroy.beatdrop.preview"));
        check(CameraEventPolicy.allowed(go, "android.intent.action.MAIN", false));
        check(CameraEventPolicy.allowed(go, "android.media.action.VIDEO_CAMERA", false));
        check(!CameraEventPolicy.allowed(go, "android.media.action.VIDEO_CAPTURE", false));
        check(!CameraEventPolicy.allowed(go, "android.intent.action.MAIN", true));
        String stable = "com.alroy.beatdrop";
        String preview = stable + ".preview";
        // Pixel Camera: platform-installed, sole UID owner.
        check(CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg}, true, false, true, false));
        check(CameraEventPolicy.isTrustedBrokerCaller(preview, pkg, new String[]{pkg}, true, false, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, new String[]{pkg}, false, true, true, false));
        // Camera Go is equivalent, identified by Google's signing certificate
        // whether or not it is platform-installed.
        check(CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go}, false, true, true, false));
        check(CameraEventPolicy.isTrustedBrokerCaller(preview, go, new String[]{go}, true, true, true, false));
        // A same-named sideload without Google's certificate is a forgery.
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go}, false, false, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go}, true, false, true, false));
        check(CameraEventPolicy.isGoogleCertificate(
                "db49f9966730c4175d2c60f854eb3ae3ae3551de371ed0004254a5ecccf4f498"));
        check(CameraEventPolicy.isGoogleCertificate(
                "d101bcb3ffcc37aba66e3809aa19df8ffe7f1401d289e2628c14e1f618e69876"));
        check(!CameraEventPolicy.isGoogleCertificate("00"));
        check(!CameraEventPolicy.isGoogleCertificate(null));
        check(!CameraEventPolicy.isTrustedBrokerCaller("other", go, new String[]{go}, false, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, "other", new String[]{pkg}, true, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go, "other"}, false, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{pkg}, false, true, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, pkg, null, true, false, true, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go}, false, true, false, false));
        check(!CameraEventPolicy.isTrustedBrokerCaller(stable, go, new String[]{go}, false, true, true, true));
        var screen = new CameraEventPolicy.Area(0, 24, 360, 800);
        var first = CameraEventPolicy.position(screen, 48, 48, 8, List.of());
        check(first.equals(new CameraEventPolicy.Area(66,712,114,760)));
        var screenshotLayout = List.of(new CameraEventPolicy.Area(8,712,56,760),
                new CameraEventPolicy.Area(156,712,204,760),
                new CameraEventPolicy.Area(304,712,352,760));
        check(CameraEventPolicy.position(screen, 48, 48, 8, screenshotLayout).equals(first));
        var second = CameraEventPolicy.position(screen, 48, 48, 8, List.of(first));
        check(second.equals(first)); var third = CameraEventPolicy.position(screen, 48, 48, 8, List.of(first, second)); check(third.equals(first)); // entries 1-3: same fixed place, overlap never hides
        check(CameraEventPolicy.position(screen, 48, 48, 8, List.of(screen)).equals(first));
        check(CameraEventPolicy.position(new CameraEventPolicy.Area(0,0,60,60),48,48,8,List.of()).equals(new CameraEventPolicy.Area(-9,-28,39,20)));
        var landscape = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(190,250,240,330)));
        check(landscape.equals(new CameraEventPolicy.Area(198,272,246,320)));
        var landscapeFree = CameraEventPolicy.position(new CameraEventPolicy.Area(30,0,800,360),
                48,48,8,List.of(new CameraEventPolicy.Area(690,0,800,360)));
        check(landscapeFree.equals(new CameraEventPolicy.Area(198,272,246,320)));
        check(CameraEventPolicy.position(screen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(114,712,122,760))).equals(first));
        check(CameraEventPolicy.position(screen, 48, 48, 8,
                List.of(new CameraEventPolicy.Area(122,712,130,760))).equals(first));
        // Camera Go layout from the CI emulator hierarchy (1280x2856): switch,
        // shutter and gallery over the mode tabs leave no Pixel slot, so the
        // button takes the free left column above the switch control.
        var goScreen = new CameraEventPolicy.Area(0, 0, 1280, 2856);
        var goControls = List.of(
                new CameraEventPolicy.Area(200, 2400, 344, 2544),
                new CameraEventPolicy.Area(544, 2376, 736, 2568),
                new CameraEventPolicy.Area(936, 2400, 1080, 2544),
                new CameraEventPolicy.Area(240, 2628, 508, 2772),
                new CameraEventPolicy.Area(508, 2628, 772, 2772),
                new CameraEventPolicy.Area(772, 2628, 1036, 2772),
                new CameraEventPolicy.Area(568, 2053, 712, 2197));
        check(CameraEventPolicy.position(goScreen, 192, 192, 32, goControls).equals(new CameraEventPolicy.Area(224,2504,416,2696)));
        check(CameraEventPolicy.position(goScreen, 192, 192, 32, goControls, go)
                .equals(new CameraEventPolicy.Area(32, 2152, 224, 2344)));
        check(CameraEventPolicy.position(goScreen, 192, 192, 32,
                List.of(new CameraEventPolicy.Area(0, 2100, 300, 2400)), go).equals(new CameraEventPolicy.Area(32,2152,224,2344)));
        System.out.println("PASS: Pixel Camera and Camera Go scope, secure-launch and placement assertions");
    }
}
