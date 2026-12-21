package com.alroy.beatdrop;

import java.util.List;
import java.util.Map;

final class DeliveryHandoffTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final String VIDEO2 = "content://media/external/video/media/2";
    private static final long CONSENT = 1_700_000_000_000L;
    private static final String DRIVE =
            "https://drive.google.com/file/d/AbcDefGhijKl/view?usp=sharing";

    public static void main(String[] args) {
        DeliveryRequest.Item ready = DeliveryRequest.associateLink(
                DeliveryRequest.capture(VIDEO, DeliveryChannel.INSTAGRAM,
                        "dancer.one", CONSENT), DRIVE);
        DeliveryRequest.Item pending = DeliveryRequest.capture(
                VIDEO2, DeliveryChannel.EMAIL, "dancer@example.com", CONSENT);
        DeliveryRequest.Item sent = DeliveryRequest.confirmOutcome(
                DeliveryRequest.beginApproval(DeliveryRequest.associateLink(
                        DeliveryRequest.capture(VIDEO2, DeliveryChannel.QR, null, CONSENT),
                        DRIVE)), true);

        String exported = DeliveryHandoff.exportJson(List.of(ready, pending, sent), CONSENT);
        Map<String, Object> root = DeliveryQueueCodec.object(
                DeliveryJson.parse(exported), "export");
        expect(DeliveryHandoff.QUEUE_KIND.equals(root.get("kind")));
        List<?> rows = DeliveryQueueCodec.array(root.get("items"), "items");
        expect(rows.size() == 2); // terminal items are not exported
        Map<String, Object> first = DeliveryQueueCodec.object(rows.get(0), "row");
        expect(ready.id().equals(first.get("id")));
        expect("AbcDefGhijKl".equals(first.get("driveFileId")));
        expect(DeliveryHandoff.driveFileId("https://photos.app.goo.gl/Abc") == null);
        expect(DeliveryHandoff.driveFileId(null) == null);

        String status = "{\"version\":1,\"kind\":\"beatdrop-delivery-status\",\"results\":["
                + "{\"id\":\"" + ready.id() + "\",\"outcome\":\"sent\"},"
                + "{\"id\":\"" + ready.id() + "\",\"outcome\":\"sent\"},"
                + "{\"id\":\"" + pending.id() + "\",\"outcome\":\"sent\"},"
                + "{\"id\":\"123e4567-e89b-42d3-a456-426614174000\","
                + "\"outcome\":\"sent\"}]}";
        DeliveryHandoff.ImportResult result = DeliveryHandoff.applyStatus(
                List.of(ready, pending), status);
        expect(result.applied() == 1);
        expect(result.ignored() == 2); // duplicate + pending cannot be sent
        expect(result.unknownIds().size() == 1);
        expect(result.items().get(0).state() == DeliveryRequest.State.SENT);
        expect(result.items().get(0).attempts() == 1);
        expect(result.items().get(1).equals(pending));

        String review = "{\"version\":1,\"kind\":\"beatdrop-delivery-status\",\"results\":["
                + "{\"id\":\"" + ready.id() + "\",\"outcome\":\"review_required\"}]}";
        DeliveryHandoff.ImportResult reviewed = DeliveryHandoff.applyStatus(
                List.of(ready), review);
        expect(reviewed.items().get(0).state() == DeliveryRequest.State.REVIEW_REQUIRED);
        // Re-importing the same status is idempotent.
        DeliveryHandoff.ImportResult again = DeliveryHandoff.applyStatus(
                reviewed.items(), review);
        expect(again.applied() == 0 && again.ignored() == 1);

        String prefix = "{\"version\":1,\"kind\":\"beatdrop-delivery-status\",\"results\":[";
        String sentRow = "{\"id\":\"" + ready.id() + "\",\"outcome\":\"sent\"}";
        String failedRow = "{\"id\":\"" + ready.id() + "\",\"outcome\":\"failed\"}";
        List<DeliveryRequest.Item> original = List.of(ready, pending);
        reject(() -> DeliveryHandoff.applyStatus(original, prefix + sentRow + "," + failedRow + "]}"));
        reject(() -> DeliveryHandoff.applyStatus(original, prefix + failedRow + "," + sentRow + "]}"));
        expect(original.get(0).state() == DeliveryRequest.State.READY && original.get(0).attempts() == 0);

        reject(() -> DeliveryHandoff.applyStatus(List.of(ready), "{bad"));
        reject(() -> DeliveryHandoff.applyStatus(List.of(ready),
                "{\"version\":2,\"kind\":\"beatdrop-delivery-status\",\"results\":[]}"));
        reject(() -> DeliveryHandoff.applyStatus(List.of(ready),
                "{\"version\":1,\"kind\":\"beatdrop-delivery-status\",\"results\":["
                        + "{\"id\":\"" + ready.id() + "\",\"outcome\":\"delivered\"}]}"));
        System.out.println("DeliveryHandoffTest OK");
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("handoff invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("invalid status file accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
