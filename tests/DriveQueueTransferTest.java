package com.alroy.beatdrop;

import java.nio.charset.StandardCharsets;
import java.util.List;

final class DriveQueueTransferTest {
    public static void main(String[] args) throws Exception {
        String video = "content://media/external/video/media/1";
        String other = "content://media/external/video/media/2";
        String drive = "https://drive.google.com/file/d/AbcDefGhijKl/view";
        var instagram = DeliveryRequest.capture(video, DeliveryChannel.INSTAGRAM,
                "dancer.one", 1_700_000_000_000L);
        var qr = DeliveryRequest.capture(video, DeliveryChannel.QR, null, 1_700_000_000_000L);
        var pendingOther = DeliveryRequest.capture(other, DeliveryChannel.EMAIL,
                "dancer@example.com", 1_700_000_000_000L);
        var ready = DeliveryHandoff.readyForTransfer(
                List.of(instagram, qr, pendingOther), video, drive);
        expect(ready.size() == 1 && ready.get(0).id().equals(instagram.id()));
        expect(ready.get(0).state() == DeliveryRequest.State.READY);
        String json = DeliveryHandoff.transferJson(
                List.of(instagram, qr, pendingOther), video, drive, 1_700_000_000_001L);
        expect(json.contains("\"driveFileId\":\"AbcDefGhijKl\""));
        expect(!json.contains("dancer@example.com"));

        expect(DriveQueueTransfer.fileName(42L)
                .equals("beatdrop-delivery-queue-42.json"));
        String body = new String(DriveQueueTransfer.multipartBody(json, 42L),
                StandardCharsets.UTF_8);
        expect(body.contains("beatdrop-delivery-queue-42.json"));
        expect(body.contains(json));
        var ok = DriveQueueTransfer.upload(
                (method, url, headers, payload) -> {
                    expect("POST".equals(method));
                    expect(url.toString().contains("uploadType=multipart"));
                    return new DriveVideoUpload.Response(200, null, null, "queueFileId1");
                }, json, 42L);
        expect("queueFileId1".equals(ok));
        try {
            DriveQueueTransfer.upload(
                    (method, url, headers, payload) ->
                            new DriveVideoUpload.Response(403, null, null, null),
                    json, 42L);
            throw new AssertionError("unconfirmed transfer accepted");
        } catch (java.io.IOException expected) { }
        System.out.println("DriveQueueTransferTest OK");
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("queue transfer invariant");
    }
}
