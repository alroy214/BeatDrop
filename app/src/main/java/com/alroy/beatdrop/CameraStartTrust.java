package com.alroy.beatdrop;

final class CameraStartTrust {
    private CameraStartTrust() {}

    static boolean eligible(String name) {
        return CameraEventPolicy.CAMERA.equals(name) || CameraEventPolicy.CAMERA_GO.equals(name);
    }

    static boolean accepts(String owner, String sender, int senderUid, int installedUid,
                           String approvedSigner, String currentSigner) {
        return CameraEventPolicy.PREVIEW.equals(owner) && eligible(sender) && senderUid >= 0
                && senderUid == installedUid && isFingerprint(approvedSigner)
                && approvedSigner.equals(currentSigner);
    }

    private static boolean isFingerprint(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }
}
