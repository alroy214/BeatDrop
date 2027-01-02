package com.alroy.beatdrop;

import java.util.List;

final class DeliveryLinkTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final long CONSENT = 1_700_000_000_000L;

    public static void main(String[] args) {
        expect(DeliveryLink.validate("https://photos.app.goo.gl/Abc").kind()
                == DeliveryLink.Kind.PHOTOS);
        expect(DeliveryLink.validate(
                "https://drive.google.com/file/d/AbcDefGhijKl/view?usp=sharing").kind()
                == DeliveryLink.Kind.DRIVE);
        expect(DeliveryLink.validate(
                "https://drive.google.com/open?id=AbcDefGhijKl").kind()
                == DeliveryLink.Kind.DRIVE);
        expect(DeliveryLink.validate(
                "https://resolver.example.invalid/v/123e4567-e89b-42d3-a456-426614174000")
                .kind() == DeliveryLink.Kind.RESOLVER);
        expect(DeliveryLink.validate(
                "https://resolver.example.invalid/r/AbcDefGhijKlMnop").kind()
                == DeliveryLink.Kind.RESOLVER);

        reject(() -> DeliveryLink.validate("http://drive.google.com/file/d/AbcDefGhijKl/view"));
        reject(() -> DeliveryLink.validate("https://drive.google.com/drive/folders/AbcDefGhijKl"));
        reject(() -> DeliveryLink.validate("https://example.invalid/watch?v=abc"));
        reject(() -> DeliveryLink.validate("https://user@example.invalid/r/AbcDefGhijKlMnop"));
        reject(() -> DeliveryLink.validate("https://example.invalid:8443/r/AbcDefGhijKlMnop"));
        reject(() -> DeliveryLink.validate("https://example.invalid/r/AbcDefGhijKlMnop#frag"));
        reject(() -> DeliveryLink.validate("not a link"));
        reject(() -> DeliveryLink.validate(null));

        DeliveryRequest.Item one = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.INSTAGRAM, "dancer.one", CONSENT);
        DeliveryRequest.Item two = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.EMAIL, "dancer@example.com", CONSENT);
        String link = "https://drive.google.com/file/d/AbcDefGhijKl/view";
        List<DeliveryRequest.Item> updated = DeliveryRequest.associateLinkToPending(
                List.of(one), VIDEO, link);
        expect(updated.get(0).state() == DeliveryRequest.State.READY);
        expect(updated.get(0).link().equals(link));
        // Ambiguity and absence stop for review and change nothing.
        rejectState(() -> DeliveryRequest.associateLinkToPending(
                List.of(one, two), VIDEO, link));
        rejectState(() -> DeliveryRequest.associateLinkToPending(
                List.of(updated.get(0)), VIDEO, link));
        rejectState(() -> DeliveryRequest.associateLinkToPending(
                List.of(one), "content://media/external/video/media/9", link));
        String token = "A".repeat(43);
        expect(DeliveryLink.validate("https://beatdrop.web.app/qr/" + token).kind()
                == DeliveryLink.Kind.RESOLVER);
        expect(DeliveryLink.validate("https://beatdrop-qr.web.app/v/" + token).kind()
                == DeliveryLink.Kind.RESOLVER);
        expect(DeliveryLink.validate("https://beatdrop.firebaseapp.com/qr/" + token).kind()
                == DeliveryLink.Kind.RESOLVER);
        reject(() -> DeliveryLink.validate("https://evil.example/qr/" + token));
        reject(() -> DeliveryLink.validate("https://beatdrop.web.app.example/qr/" + token));
        reject(() -> DeliveryLink.validate("https://beatdrop.web.app/qr/" + token + "?x=1"));
        reject(() -> DeliveryLink.validate("https://beatdrop.web.app/qr/" + token + "#x"));
        reject(() -> DeliveryLink.validate("https://beatdrop.web.app/qr/short"));
        reject(() -> DeliveryLink.validate("https://beatdrop-qr.web.app/qr/" + token));
        System.out.println("DeliveryLinkTest OK");
    }

    private static void expect(boolean value) {
        if (!value) throw new AssertionError("delivery link invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("invalid link accepted"); }
        catch (IllegalArgumentException expected) { }
    }

    private static void rejectState(Runnable run) {
        try { run.run(); throw new AssertionError("ambiguous association accepted"); }
        catch (IllegalStateException expected) { }
    }
}
