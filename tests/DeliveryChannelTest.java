package com.alroy.beatdrop;

final class DeliveryChannelTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final long CONSENT = 1_700_000_000_000L;
    private static final String LINK = "https://drive.google.com/file/d/AbcDefGhijKl/view?usp=sharing";

    public static void main(String[] args) {
        identifiers();
        lifecycle();
        System.out.println("DeliveryChannelTest OK");
    }

    private static void identifiers() {
        expect(DeliveryChannel.QR.normalizeIdentifier(null).isEmpty());
        expect(DeliveryChannel.QR.normalizeIdentifier("  ").isEmpty());
        reject(() -> DeliveryChannel.QR.normalizeIdentifier("someone"));

        expect(DeliveryChannel.INSTAGRAM.normalizeIdentifier(" @Dancer.One ")
                .equals("dancer.one"));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier("@"));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier(".dancer"));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier("dancer."));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier("dan..cer"));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier("dan cer"));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier(
                "https://instagram.com/dancer"));
        reject(() -> DeliveryChannel.INSTAGRAM.normalizeIdentifier("a".repeat(31)));

        expect(DeliveryChannel.WHATSAPP_DRAFT.normalizeIdentifier("+1 202 555 0100")
                .equals("+12025550100"));
        reject(() -> DeliveryChannel.WHATSAPP_DRAFT.normalizeIdentifier("2025550100"));

        expect(DeliveryChannel.EMAIL.normalizeIdentifier(" Dancer@Example.COM ")
                .equals("dancer@example.com"));
        reject(() -> DeliveryChannel.EMAIL.normalizeIdentifier("dancer@example"));
        reject(() -> DeliveryChannel.EMAIL.normalizeIdentifier("dancer@@example.com"));
        reject(() -> DeliveryChannel.EMAIL.normalizeIdentifier("dan..cer@example.com"));
        reject(() -> DeliveryChannel.EMAIL.normalizeIdentifier("@example.com"));
        reject(() -> DeliveryChannel.EMAIL.normalizeIdentifier("dancer@example..com"));

        expect(DeliveryChannel.QR.masked(null).equals("QR"));
        expect(DeliveryChannel.INSTAGRAM.masked("@dancer.one").equals("@d\u2022\u2022\u2022e"));
        expect(DeliveryChannel.WHATSAPP_DRAFT.masked("+12025550100")
                .equals("+1\u2022\u2022\u20220100"));
        expect(DeliveryChannel.EMAIL.masked("dancer@example.com")
                .equals("d\u2022\u2022\u2022r@example.com"));
    }

    private static void lifecycle() {
        DeliveryRequest.Item pending = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.INSTAGRAM, "@Dancer.One", CONSENT);
        expect(pending.state() == DeliveryRequest.State.PENDING_LINK);
        expect(pending.identifier().equals("dancer.one"));
        expect(pending.key().equals(VIDEO + "|INSTAGRAM|dancer.one"));

        rejectState(() -> DeliveryRequest.beginApproval(pending));
        reject(() -> DeliveryRequest.associateLink(pending, " "));
        DeliveryRequest.Item ready = DeliveryRequest.associateLink(pending, LINK);
        expect(ready.state() == DeliveryRequest.State.READY);
        rejectState(() -> DeliveryRequest.associateLink(ready, LINK));
        rejectState(() -> DeliveryRequest.confirmOutcome(ready, true));

        DeliveryRequest.Item awaiting = DeliveryRequest.beginApproval(ready);
        rejectState(() -> DeliveryRequest.cancel(awaiting));
        DeliveryRequest.Item unknown = DeliveryRequest.outcomeUnknown(awaiting);
        expect(unknown.state() == DeliveryRequest.State.REVIEW_REQUIRED);
        rejectState(() -> DeliveryRequest.cancel(unknown));
        expect(DeliveryRequest.reconcile(unknown, false).state() == DeliveryRequest.State.READY);
        expect(unknown.attempts() == 1);
        expect(DeliveryRequest.reconcile(unknown, true).state()
                == DeliveryRequest.State.SENT);

        DeliveryRequest.Item retry = DeliveryRequest.beginApproval(
                DeliveryRequest.reconcile(unknown, false));
        expect(DeliveryRequest.confirmOutcome(retry, true).state()
                == DeliveryRequest.State.SENT);
        expect(DeliveryRequest.confirmOutcome(retry, false).state()
                == DeliveryRequest.State.FAILED);

        expect(DeliveryRequest.cancel(pending).state()
                == DeliveryRequest.State.CANCELLED);
        expect(DeliveryRequest.cancel(ready).state()
                == DeliveryRequest.State.CANCELLED);

        DeliveryRequest.Item qr = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.QR, null, CONSENT);
        expect(qr.key().equals(VIDEO + "|QR|"));
        reject(() -> DeliveryRequest.capture(VIDEO, DeliveryChannel.EMAIL,
                "dancer@example.com", 0));
        reject(() -> DeliveryRequest.capture("content://media/external/video/media/x",
                DeliveryChannel.QR, null, CONSENT));
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("delivery channel invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("invalid identifier accepted"); }
        catch (IllegalArgumentException expected) { }
    }

    private static void rejectState(Runnable run) {
        try { run.run(); throw new AssertionError("unsafe transition accepted"); }
        catch (IllegalStateException expected) { }
    }
}
