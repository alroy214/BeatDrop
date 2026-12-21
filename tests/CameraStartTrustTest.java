package com.alroy.beatdrop;

public final class CameraStartTrustTest {
    static void check(boolean result) { if (!result) throw new AssertionError(); }

    public static void main(String[] args) {
        String preview = CameraEventPolicy.PREVIEW;
        String signer = "0123456789abcdef".repeat(4);
        String rotated = "fedcba9876543210".repeat(4);
        String pixel = CameraEventPolicy.CAMERA;
        String go = CameraEventPolicy.CAMERA_GO;
        check(CameraStartTrust.accepts(preview, pixel, 10123, 10123, signer, signer));
        check(CameraStartTrust.accepts(preview, go, 10124, 10124, signer, signer));
        check(!CameraStartTrust.accepts("com.alroy.beatdrop", pixel, 10123, 10123, signer, signer));
        check(!CameraStartTrust.accepts(preview, null, 10123, 10123, signer, signer));
        check(!CameraStartTrust.accepts(preview, go, -1, -1, signer, signer));
        check(!CameraStartTrust.accepts(preview, go, 10124, 10123, signer, signer));
        check(!CameraStartTrust.accepts(preview, go, 10124, 10124, signer, rotated));
        check(!CameraStartTrust.accepts(preview, go, 10124, 10124, null, signer));
        check(!CameraStartTrust.accepts(preview, go, 10124, 10124, "bogus", "bogus"));
        check(!CameraStartTrust.accepts(preview, go, 10124, 10124, signer, null));
        check(!CameraStartTrust.accepts(preview, go + ".other", 10124, 10124, signer, signer));
        System.out.println("PASS: exact Preview owner and camera package + UID + approved current signer required");
    }
}
