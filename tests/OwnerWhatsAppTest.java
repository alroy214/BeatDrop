package com.alroy.beatdrop;

final class OwnerWhatsAppTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final long CONSENT = 1_700_000_000_000L;
    private static final String LINK =
            "https://drive.google.com/file/d/AbcDefGhijKl/view?usp=sharing";

    public static void main(String[] args) {
        expect(OwnerWhatsApp.normalize("+1 202 555 0100").equals("+12025550100"));
        expect(OwnerWhatsApp.normalize("0012025550100").equals("+12025550100"));
        expect(OwnerWhatsApp.masked("+1 202 555 0100").equals("+1\u2022\u2022\u20220100"));
        reject(() -> OwnerWhatsApp.normalize("202 555 0100"));
        reject(() -> OwnerWhatsApp.normalize("not a number"));
        reject(() -> OwnerWhatsApp.normalize(null));
        reject(() -> OwnerWhatsApp.masked(""));

        expect(OwnerWhatsApp.isSelf("+1 202 555 0100", "+12025550100"));
        expect(OwnerWhatsApp.isSelf("0012025550100", "+1 (202) 555-0100"));
        expect(!OwnerWhatsApp.isSelf("+1 202 555 0100", "+1 202 555 0101"));
        expect(!OwnerWhatsApp.isSelf(null, "+12025550100"));
        expect(!OwnerWhatsApp.isSelf("+12025550100", "dancer@example.com"));

        expect(OwnerWhatsApp.message(LINK).equals(LINK));
        reject(() -> OwnerWhatsApp.message("https://example.invalid/not-a-video"));
        reject(() -> OwnerWhatsApp.message(null));

        DeliveryRequest.Item pending = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.INSTAGRAM, "dancer.handle", CONSENT);
        expect(!OwnerWhatsApp.eligible(pending));
        DeliveryRequest.Item ready = DeliveryRequest.associateLink(pending, LINK);
        expect(OwnerWhatsApp.eligible(ready));
        DeliveryRequest.Item review = DeliveryRequest.outcomeUnknown(
                DeliveryRequest.beginApproval(ready));
        expect(!OwnerWhatsApp.eligible(review));
        System.out.println("OwnerWhatsAppTest OK");
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("owner WhatsApp invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("invalid owner number accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
