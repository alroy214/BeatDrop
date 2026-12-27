package com.alroy.beatdrop;

import java.io.IOException;

final class ManagedDriveHandoffTest {
    private static final String CLIP = "content://media/external/video/media/1";
    private static final String OTHER = "content://media/external/video/media/2";
    private static final String FILE = "SyntheticVideo_123";

    public static void main(String[] args) throws IOException {
        int[] uploads = {0};
        int[] permissions = {0};
        DriveVideoUpload.Transport synthetic = (method, url, headers, body) -> {
            if (method.equals("POST") && url.getPath().endsWith("/permissions")) {
                check(url.getPath().equals("/drive/v3/files/" + FILE + "/permissions"));
                permissions[0]++;
                return new DriveVideoUpload.Response(200, null, null, "syntheticPermission");
            }
            if (method.equals("POST") && url.getPath().equals("/upload/drive/v3/files")) {
                uploads[0]++;
                return new DriveVideoUpload.Response(200,
                        "https://www.googleapis.com/upload/drive/v3/files?upload_id=fixture", null, null);
            }
            if (method.equals("GET") && url.getPath().equals("/drive/v3/files/" + FILE))
                return new DriveVideoUpload.Response(200, null, null, FILE,
                        "https://drive.google.com/file/d/" + FILE + "/view?resourcekey=0-Test_Key");
            if (method.equals("PUT") && body.length == 7)
                return new DriveVideoUpload.Response(201, null, null, FILE);
            throw new AssertionError("Unexpected provider call");
        };
        var session = DriveVideoUpload.begin(synthetic, "synthetic.mp4", "video/mp4", 7);
        var uploaded = DriveVideoUpload.append(synthetic, session, 0, new byte[7]);
        check(uploaded.completed() && uploads[0] == 1 && permissions[0] == 0);
        DriveLinkReview review = new DriveLinkReview();
        DriveShareConsent consent = new DriveShareConsent(uploaded.fileId());
        DriveLinkAttempt publication = new DriveLinkAttempt();
        Runnable createLink = () -> {
            try {
                review.remember(CLIP, publication.finish(
                        synthetic, uploaded.fileId()).toString());
            } catch (IOException e) { throw new AssertionError(e); }
        };
        consent.confirmFor("UnrelatedVideo", createLink);
        check(permissions[0] == 0);
        consent.confirmFor(uploaded.fileId(), createLink);
        consent.confirmFor(uploaded.fileId(), createLink);
        var item = DeliveryRequest.capture(CLIP, DeliveryChannel.QR, null, 1L);
        String approved = review.forVideo(CLIP);
        check(review.forVideo(OTHER) == null);
        var plan = ManagedDriveHandoff.forward(item, ManagedQr.State.PENDING, CLIP, approved);
        check(plan.publish() && plan.item().state() == DeliveryRequest.State.READY);
        check(plan.item().link().equals(approved) && plan.item().id().equals(item.id()));
        check(ManagedDriveHandoff.forward(plan.item(), ManagedQr.State.PUBLICATION_PENDING,
                CLIP, approved).publish());
        check(!ManagedDriveHandoff.forward(plan.item(), ManagedQr.State.READY,
                CLIP, approved).publish());
        reject(() -> ManagedDriveHandoff.forward(item, ManagedQr.State.PENDING, OTHER, approved));
        reject(() -> ManagedDriveHandoff.forward(plan.item(), ManagedQr.State.PENDING,
                CLIP, "https://drive.google.com/file/d/AnotherVideo/view"));
        reject(() -> ManagedDriveHandoff.forward(item, ManagedQr.State.REVOCATION_PENDING, CLIP, approved));
        reject(() -> ManagedDriveHandoff.forward(item, ManagedQr.State.PENDING, CLIP, null));
        // Regular queue return: any pending channel accepts the Drive link.
        for (DeliveryChannel channel : new DeliveryChannel[]{
                DeliveryChannel.WHATSAPP_DRAFT, DeliveryChannel.EMAIL,
                DeliveryChannel.INSTAGRAM, DeliveryChannel.QR}) {
            String identifier = switch (channel) {
                case QR -> null;
                case WHATSAPP_DRAFT -> "+15550000000";
                case EMAIL -> "synthetic@example.com";
                case INSTAGRAM -> "synthetic";
            };
            var pending = DeliveryRequest.capture(CLIP, channel, identifier, 2L);
            check(approved.equals(
                    ManagedDriveHandoff.queueLink(pending, CLIP, approved)));
            var ready = DeliveryRequest.associateLink(pending, approved);
            check(ManagedDriveHandoff.queueLink(ready, CLIP, approved) == null);
            reject(() -> ManagedDriveHandoff.queueLink(pending, OTHER, approved));
            reject(() -> ManagedDriveHandoff.queueLink(ready, CLIP,
                    "https://drive.google.com/file/d/AnotherVideo/view"));
            reject(() -> ManagedDriveHandoff.queueLink(pending, CLIP, null));
        }
        check(uploads[0] == 1 && permissions[0] == 1);
        System.out.println("ManagedDriveHandoffTest OK (one synthetic upload, one permission, no repeats)");
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void reject(Runnable callback) {
        try { callback.run(); throw new AssertionError("Invalid receipt accepted"); }
        catch (IllegalArgumentException | IllegalStateException expected) { }
    }
}
