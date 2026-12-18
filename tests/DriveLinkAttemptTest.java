package com.alroy.beatdrop;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

public final class DriveLinkAttemptTest {
    public static void main(String[] args) throws IOException {
        String id = "SyntheticVideo_123";
        String keyed = "https://drive.google.com/file/d/" + id + "/view?resourcekey=0-Key";
        AtomicInteger posts = new AtomicInteger(), reads = new AtomicInteger();
        DriveVideoUpload.Transport transport = (method, url, headers, body) -> {
            if (method.equals("POST") && url.getPath().equals("/drive/v3/files/" + id + "/permissions")) {
                posts.incrementAndGet();
                return new DriveVideoUpload.Response(200, null, null, "SyntheticPermission");
            }
            if (!method.equals("GET") || !url.getPath().equals("/drive/v3/files/" + id) || body.length != 0) {
                throw new AssertionError("Unexpected Drive metadata request");
            }
            return switch (reads.incrementAndGet()) {
                case 1 -> new DriveVideoUpload.Response(503, null, null, null);
                case 2 -> new DriveVideoUpload.Response(200, null, null, id,
                        "https://drive.google.com/file/d/WrongVideo_123/view");
                default -> new DriveVideoUpload.Response(200, null, null, id, keyed + "&usp=sharing");
            };
        };
        DriveLinkAttempt attempt = new DriveLinkAttempt();
        for (int i = 0; i < 2; i++) {
            try { attempt.finish(transport, id); throw new AssertionError("Unconfirmed link was returned"); }
            catch (IOException expected) { /* provider error or different file */ }
            if (!attempt.viewingPermissionConfirmedFor(id) || attempt.viewingPermissionConfirmedFor("OtherVideo_123")) {
                throw new AssertionError("Viewing permission confirmation was lost or attached to another video");
            }
        }
        if (!keyed.equals(attempt.finish(transport, id).toString()) || posts.get() != 1 || reads.get() != 3) {
            throw new AssertionError("Provider link or permission retry did not match");
        }
    }
}
