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
        var hidden = CameraEventPolicy.Mode.HIDDEN;
        var ready = CameraEventPolicy.Mode.VIDEO_READY;
        var recording = CameraEventPolicy.Mode.RECORDING;
        var uncertain = CameraEventPolicy.Mode.VIDEO_UNCERTAIN;
        check(CameraEventPolicy.mode(false,false,false,false) == hidden);
        check(CameraEventPolicy.mode(false,true,false,false) == ready);
        check(CameraEventPolicy.mode(true,true,false,false) == ready);
        check(CameraEventPolicy.mode(true,false,false,false) == uncertain);
        check(CameraEventPolicy.mode(true,false,true,false) == recording);
        check(CameraEventPolicy.mode(true,true,true,false) == recording);
        check(CameraEventPolicy.mode(false,false,true,true) == recording);
        check(CameraEventPolicy.mode(true,true,false,true) == hidden);
        check(CameraEventPolicy.mode(false,false,false,true) == hidden);
        var host = new CameraEventPolicy.Area(0,0,360,800);
        var safe = new CameraEventPolicy.Area(0,24,360,780);
        var settings = new CameraEventPolicy.Area(300,714,348,762);
        var expected = new CameraEventPolicy.Area(12,714,60,762);
        check(expected.equals(CameraEventPolicy.mirror(host,safe,settings,List.of(settings))));
        check(CameraEventPolicy.mirror(host,safe,settings,List.of(expected)) == null);
        check(CameraEventPolicy.mirror(host,safe,null,List.of()) == null);
        check(CameraEventPolicy.mirror(host,safe,new CameraEventPolicy.Area(12,714,60,762),List.of()) == null);
        check(CameraEventPolicy.mirror(host,safe,new CameraEventPolicy.Area(300,60,348,108),List.of()) == null);
        check(CameraEventPolicy.mirror(host,new CameraEventPolicy.Area(30,24,360,780),settings,List.of()) == null);
        var wide = new CameraEventPolicy.Area(30,0,800,360);
        var wideSettings = new CameraEventPolicy.Area(732,298,780,346);
        check(new CameraEventPolicy.Area(50,298,98,346)
                .equals(CameraEventPolicy.mirror(wide,wide,wideSettings,List.of())));
        System.out.println("PASS: 24 camera scope, mode and mirrored placement assertions");
    }
}
