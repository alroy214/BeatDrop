package com.alroy.beatdrop;

final class VideoAttachmentTest {
    public static void main(String[] args) {
        expect(true, "content://media/external/video/media/25");
        expect(true, "content://media/external/video/media/9223372036854775807");
        expect(false, null);
        expect(false, "content://media/external/video/media");
        expect(false, "content://media/external/images/media/25");
        expect(false, "content://media/external/video/media/25?flag=1");
        expect(false, "content://media/external/video/media/25/extra");
        expect(false, "content://com.example.documents/external/video/media/25");
        expect(false, "file:///storage/emulated/0/DCIM/clip.mp4");
        expect(false, "https://example.invalid/clip.mp4");
        expect(false, "content://media/external/video/media/%32%35");
    }

    private static void expect(boolean allowed, String path) {
        if (allowed != VideoAttachment.isLocalVideo(path)) {
            throw new AssertionError("Unexpected result for synthetic URI: " + path);
        }
    }
}
