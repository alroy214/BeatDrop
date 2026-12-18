package com.alroy.beatdrop;

final class QrDeliveryTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final long CONSENT = 1_700_000_000_000L;
    private static final String LINK =
            "https://drive.google.com/file/d/AbcDefGhijKl/view?usp=sharing";

    public static void main(String[] args) {
        DeliveryRequest.Item pending = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.QR, null, CONSENT);
        expect(QrDelivery.state(pending) == QrDelivery.ResolverState.PENDING);
        expect(QrDelivery.payload(pending).equals("urn:uuid:" + pending.id()));

        DeliveryRequest.Item ready = DeliveryRequest.associateLink(pending, LINK);
        expect(QrDelivery.state(ready) == QrDelivery.ResolverState.READY);
        expect(QrDelivery.payload(ready).equals(LINK));

        DeliveryRequest.Item revoked = QrDelivery.revoke(ready);
        expect(QrDelivery.state(revoked) == QrDelivery.ResolverState.REVOKED);
        rejectState(() -> QrDelivery.payload(revoked));
        rejectState(() -> QrDelivery.revoke(revoked));
        expect(QrDelivery.state(QrDelivery.revoke(pending))
                == QrDelivery.ResolverState.REVOKED);

        DeliveryRequest.Item email = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.EMAIL, "dancer@example.com", CONSENT);
        reject(() -> QrDelivery.state(email));
        reject(() -> QrDelivery.revoke(email));
        System.out.println("QrDeliveryTest OK");
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("QR delivery invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("non-QR item accepted"); }
        catch (IllegalArgumentException expected) { }
    }

    private static void rejectState(Runnable run) {
        try { run.run(); throw new AssertionError("revoked QR accepted"); }
        catch (IllegalStateException expected) { }
    }
}
