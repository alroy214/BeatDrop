package com.alroy.beatdrop;

import java.util.List;

final class DeliveryQueueCodecTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final String VIDEO2 = "content://media/external/video/media/2";
    private static final long CONSENT = 1_700_000_000_000L;

    public static void main(String[] args) {
        roundTrip();
        legacyMigration();
        corruptFailsClosed();
        System.out.println("DeliveryQueueCodecTest OK");
    }

    private static void roundTrip() {
        DeliveryRequest.Item pending = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.INSTAGRAM, "@dancer.one", CONSENT);
        DeliveryRequest.Item ready = DeliveryRequest.associateLink(
                DeliveryRequest.capture(VIDEO2, DeliveryChannel.EMAIL,
                        "dancer@example.com", CONSENT),
                "https://photos.app.goo.gl/Abc");
        DeliveryRequest.Item qr = DeliveryRequest.capture(
                VIDEO2, DeliveryChannel.QR, null, CONSENT);
        List<DeliveryRequest.Item> items = List.of(pending, ready, qr);
        String encoded = DeliveryQueueCodec.encode(items);
        expect(encoded.contains("\"version\":2"));
        DeliveryQueueCodec.Decoded decoded = DeliveryQueueCodec.decode(encoded);
        expect(!decoded.migrated());
        expect(decoded.items().equals(items));
        expect(DeliveryQueueCodec.decode("[]").items().isEmpty());
        expect(DeliveryQueueCodec.decode(null).items().isEmpty());
    }

    private static void legacyMigration() {
        String legacy = "[{\"video\":\"" + VIDEO + "\",\"number\":\"+1 202 555 0100\","
                + "\"link\":\"https://photos.app.goo.gl/Abc\",\"state\":\"READY\"},"
                + "{\"video\":\"" + VIDEO2 + "\",\"number\":\"+442071234567\","
                + "\"link\":\"https://photos.app.goo.gl/Def\","
                + "\"state\":\"USER_CONFIRMED_SENT\"},"
                + "{\"video\":\"" + VIDEO2 + "\",\"number\":\"+442071234568\","
                + "\"link\":\"https://photos.app.goo.gl/Ghi\",\"state\":\"REVIEW_REQUIRED\"},"
                + "{\"video\":\"" + VIDEO + "\",\"number\":\"+442071234569\","
                + "\"link\":\"https://photos.app.goo.gl/Jkl\",\"state\":\"CANCELLED\"}]";
        DeliveryQueueCodec.Decoded decoded = DeliveryQueueCodec.decode(legacy);
        expect(decoded.migrated());
        expect(decoded.items().size() == 4);
        DeliveryRequest.Item first = decoded.items().get(0);
        expect(first.channel() == DeliveryChannel.WHATSAPP_DRAFT);
        expect(first.identifier().equals("+12025550100"));
        expect(first.state() == DeliveryRequest.State.READY);
        expect(first.consentEpochMillis() == 0);
        expect(decoded.items().get(1).state() == DeliveryRequest.State.SENT);
        expect(decoded.items().get(2).state() == DeliveryRequest.State.REVIEW_REQUIRED);
        expect(decoded.items().get(3).state() == DeliveryRequest.State.CANCELLED);
        // Deterministic legacy ids: re-decoding yields identical items, and
        // the migrated queue round-trips as v2.
        expect(DeliveryQueueCodec.decode(legacy).items().equals(decoded.items()));
        expect(DeliveryQueueCodec.decode(DeliveryQueueCodec.encode(decoded.items()))
                .items().equals(decoded.items()));
    }

    private static void corruptFailsClosed() {
        reject(() -> DeliveryQueueCodec.decode("{not json"));
        reject(() -> DeliveryQueueCodec.decode("{\"version\":3,\"items\":[]}"));
        reject(() -> DeliveryQueueCodec.decode("{\"version\":2}"));
        reject(() -> DeliveryQueueCodec.decode(
                "[{\"video\":\"" + VIDEO + "\",\"number\":\"123\","
                        + "\"link\":\"https://photos.app.goo.gl/Abc\",\"state\":\"READY\"}]"));
        reject(() -> DeliveryQueueCodec.decode(
                "[{\"video\":\"" + VIDEO + "\",\"number\":\"+12025550100\","
                        + "\"link\":\"https://example.invalid/x\",\"state\":\"READY\"}]"));
        String row = "{\"id\":\"123e4567-e89b-42d3-a456-426614174000\",\"video\":\""
                + VIDEO + "\",\"channel\":\"EMAIL\",\"identifier\":\"dancer@example.com\","
                + "\"consent\":1,\"link\":null,\"state\":\"PENDING_LINK\",\"attempts\":0}";
        reject(() -> DeliveryQueueCodec.decode(
                "{\"version\":2,\"items\":[" + row + "," + row + "]}"));
        reject(() -> DeliveryQueueCodec.decode(
                "{\"version\":2,\"items\":[" + row.replace("EMAIL", "SMS") + "]}"));
        reject(() -> DeliveryQueueCodec.decode(
                "{\"version\":2,\"items\":[" + row.replace("\"attempts\":0", "\"attempts\":-1")
                        + "]}"));
        reject(() -> DeliveryJson.parse("{\"a\":1,\"a\":2}"));
        reject(() -> DeliveryJson.parse("[1,]"));
        reject(() -> DeliveryJson.parse("\"unterminated"));
        expect(DeliveryJson.write(DeliveryJson.parse("{\"a\":[1,\"x\\n\",null,true]}"))
                .equals("{\"a\":[1,\"x\\n\",null,true]}"));
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("queue codec invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("corrupt queue accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
