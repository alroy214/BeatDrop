package com.alroy.beatdrop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class DriveVideoUploadTest {
    private static final String LOCATION = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=opaque";
    public static void main(String[] args) throws IOException {
        int chunk = DriveVideoUpload.CHUNK_BYTES;
        long total = chunk + 7L;
        var session = DriveVideoUpload.begin((method, url, headers, body) -> {
            require(method.equals("POST") && url.toString().endsWith("uploadType=resumable&fields=id"));
            require(headers.get("X-Upload-Content-Length").equals(Long.toString(total)));
            require(new String(body, StandardCharsets.UTF_8).contains("clip\\\".mp4"));
            return new DriveVideoUpload.Response(200, LOCATION, null, null);
        }, "clip\".mp4", "video/mp4", total);
        require(!session.toString().contains("opaque"));
        var partial = DriveVideoUpload.append((method, url, headers, body) -> {
            require(method.equals("PUT") && url.toString().equals(LOCATION));
            require(headers.get("Content-Range").equals("bytes 0-" + (chunk - 1) + "/" + total));
            return new DriveVideoUpload.Response(308, null, "bytes=0-262143", null);
        }, session, 0, new byte[chunk]);
        require(!partial.completed() && partial.acknowledgedBytes() == 262144);
        var resumed = DriveVideoUpload.query((method, url, headers, body) -> {
            require(body.length == 0 && headers.get("Content-Range").equals("bytes */" + total));
            return new DriveVideoUpload.Response(308, null, "bytes=0-" + (chunk - 1), null);
        }, session);
        require(resumed.acknowledgedBytes() == chunk);
        var complete = DriveVideoUpload.append((method, url, headers, body) -> {
            require(headers.get("Content-Range").equals("bytes " + chunk + "-" + (total - 1) + "/" + total));
            return new DriveVideoUpload.Response(201, null, null, "file_1");
        }, session, chunk, new byte[7]);
        require(complete.completed() && complete.fileId().equals("file_1") && complete.acknowledgedBytes() == total);
        var link = DriveVideoUpload.allowAnyoneWithLink((method, url, headers, body) -> {
            require(method.equals("POST") && url.getPath().equals("/drive/v3/files/file_1/permissions"));
            require(new String(body, StandardCharsets.UTF_8).contains("\"allowFileDiscovery\":false"));
            return new DriveVideoUpload.Response(200, null, null, "anyoneWithLink");
        }, complete.fileId());
        require(link.toString().equals("https://drive.google.com/file/d/file_1/view"));
        require(VideoDeliveryLink.validate(link.toString()).equals(link.toString()));
        String message = ShareMessage.render("Video: {link}", link.toString());
        var draft = new Delivery.Item("content://media/external/video/media/1", "+12025550100",
                link.toString(), message, Delivery.State.READY);
        require(draft.message().equals("Video: " + link));
        require(Delivery.begin(draft).state() == Delivery.State.REVIEW_REQUIRED);
        require(VideoDeliveryLink.validate("https://photos.app.goo.gl/Existing").contains("Existing"));
        for (String unsafe : new String[]{link+"?next=evil", link+"#example", LOCATION}) {
            try {
                VideoDeliveryLink.validate(unsafe);
                throw new AssertionError("Unrecognized recipient link was accepted");
            } catch (IllegalArgumentException expected) { /* no recipient link */ }
        }
        try {
            DriveVideoUpload.query((m,u,h,b) -> new DriveVideoUpload.Response(404, null, null, null), session);
            throw new AssertionError("Expired session was accepted");
        } catch (DriveVideoUpload.ExpiredSession expected) { /* requires a new explicit upload */ }
        try {
            DriveVideoUpload.query((m,u,h,b) -> new DriveVideoUpload.Response(503, null, null, null), session);
            throw new AssertionError("Failed server request was accepted");
        } catch (DriveVideoUpload.ExpiredSession error) {
            throw new AssertionError("Transient error discarded the resumable session");
        } catch (IOException expected) { /* resume stays available */ }
        try {
            DriveVideoUpload.query((m,u,h,b) -> new DriveVideoUpload.Response(401, null, null, null), session);
            throw new AssertionError("Unauthorized session was accepted");
        } catch (DriveVideoUpload.AuthorizationExpired expected) { /* require fresh authorization */ }
        reject(() -> DriveVideoUpload.begin((m,u,h,b) ->
                new DriveVideoUpload.Response(200, "https://www.googleapis.com.example/upload/drive/v3/files?upload_id=x", null, null),
                "clip.mp4", "video/mp4", total));
        reject(() -> DriveVideoUpload.append((m,u,h,b) -> new DriveVideoUpload.Response(200, null, null, "bad_early"),
                session, 0, new byte[chunk]));
        reject(() -> DriveVideoUpload.query((m,u,h,b) -> new DriveVideoUpload.Response(308, null, "bytes=0-9999999999", null), session));
        reject(() -> DriveVideoUpload.allowAnyoneWithLink((m,u,h,b) -> new DriveVideoUpload.Response(403, null, null, null), "file_1"));
    }
    private static void require(boolean result) { if (!result) throw new AssertionError("Unexpected Drive protocol outcome"); }
    private static void reject(Failure action) {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Invalid completion or endpoint was accepted");
    }
    interface Failure { void run() throws IOException; }
}
