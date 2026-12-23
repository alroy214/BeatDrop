package com.alroy.beatdrop;

import java.util.List;

/**
 * QR self-registration (#6): browser-encrypted payloads decrypt on-device,
 * and merged registrations dedupe into the normal approval queue.
 */
final class QrRegistrationTest {
    private static final String VIDEO = "content://media/external/video/media/1";
    private static final String OTHER_VIDEO = "content://media/external/video/media/2";
    private static final long CONSENT = 1_798_000_000_000L;
    private static final String LINK = "https://photos.app.goo.gl/Synthetic_123";

    // Synthetic vector generated with WebCrypto exactly as recipient.js
    // encrypts (ECDH P-256 + HKDF-SHA256 + AES-256-GCM, token salt/AAD).
    private static final String TOKEN = "SyntheticToken_0123456789-abcdefghijklmnop";
    private static final String PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg0LAYLprEyzWJYT0tXRVNk_saz6IITDO7pB-pnUpNa3mhRANCAAQsYJ5R-2f0MuarEjYuUcculKqX3VXaYpDGJJWG9jt-OT8kbgdol7Xq97PrJs0EgPzREMMD7b4YLAEBn5Tox3cG";
    private static final String EPHEMERAL_KEY =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE8eouT5vZB5SIswbFgXk7RrLXAo-VWhKBsnVqzfLjkNUjmPjbNM_7vM55vPvQo0MDI3IyvZvxsKSWeDFNmbqJ2A";
    private static final String IV = "Isa96eDSLgsuokUA";
    private static final String CIPHERTEXT =
            "5RLE_3gpDFkhv6FupXWh59aWR02dFplk-AoLrqjIucGuh14IYnPJUEaDuFcywFAg13KcrgJrX7bpC_a_gP_cR9159pPSQPg8D5UlgMofzv6XcrwcFUqTmmpcUMZfO23nYZgaKqYMjjfREnRRkdil6QMxAtPcG9jgNpx8B2Xb";

    public static void main(String[] args) {
        String plaintext = QrRegistrationCrypto.decrypt(
                PRIVATE_KEY, TOKEN, EPHEMERAL_KEY, IV, CIPHERTEXT);
        check(plaintext.equals("{\"channel\":\"email\","
                + "\"identifier\":\"synthetic@example.invalid\",\"consent\":true,"
                + "\"consentEpochMillis\":1798000000000}"));
        // Wrong token (AAD/salt) and tampered ciphertext must not decrypt.
        reject(() -> QrRegistrationCrypto.decrypt(
                PRIVATE_KEY, TOKEN + "x", EPHEMERAL_KEY, IV, CIPHERTEXT));
        reject(() -> QrRegistrationCrypto.decrypt(
                PRIVATE_KEY, TOKEN, EPHEMERAL_KEY, IV,
                CIPHERTEXT.substring(0, CIPHERTEXT.length() - 2) + "AA"));

        var keys = QrRegistrationCrypto.generate();
        check(QrRegistrationCrypto.isPublicKey(keys.publicKey()));
        check(!QrRegistrationCrypto.isPublicKey(keys.privateKey()));
        check(!QrRegistrationCrypto.isPublicKey("not-a-key"));

        // Managed QR entries now carry a registration key pair.
        var entry = ManagedQr.create(ManagedQr.DEFAULT_ORIGIN);
        check(entry.registration());
        check(entry.origin().equals("https://beatdrop-qr-resolver.vercel.app"));
        check(ManagedQr.acknowledge(entry, ManagedQr.Action.RESERVE, true, true)
                .recipientUrl().startsWith(ManagedQr.DEFAULT_ORIGIN + "/v/"));

        // Merge: pending without a link, deduped on re-fetch and against
        // a manual capture of the same recipient.
        var qr = DeliveryRequest.capture(VIDEO, DeliveryChannel.QR, null, CONSENT);
        var manual = DeliveryRequest.capture(
                VIDEO, DeliveryChannel.EMAIL, "dancer@example.com", CONSENT);
        var registrations = List.of(
                new DeliveryRequest.RegisteredRecipient(
                        DeliveryChannel.WHATSAPP_DRAFT, "+972500000000", CONSENT),
                new DeliveryRequest.RegisteredRecipient(
                        DeliveryChannel.INSTAGRAM, "@Synthetic.Dancer", CONSENT),
                new DeliveryRequest.RegisteredRecipient(
                        DeliveryChannel.EMAIL, "dancer@example.com", CONSENT));
        var merged = DeliveryRequest.mergeRegistrations(
                List.of(qr, manual), VIDEO, registrations, null);
        check(merged.size() == 4);
        check(merged.stream().filter(item -> item.channel() == DeliveryChannel.WHATSAPP_DRAFT)
                .findFirst().orElseThrow().state() == DeliveryRequest.State.PENDING_LINK);
        check(merged.stream().filter(item -> item.channel() == DeliveryChannel.INSTAGRAM)
                .findFirst().orElseThrow().identifier().equals("synthetic.dancer"));
        check(DeliveryRequest.mergeRegistrations(merged, VIDEO, registrations, null)
                .size() == merged.size());

        // With a known link, new registrations start READY for approval.
        var readyMerged = DeliveryRequest.mergeRegistrations(
                List.of(qr), VIDEO, registrations, LINK);
        check(readyMerged.size() == 4);
        check(readyMerged.stream().skip(1).allMatch(
                item -> item.state() == DeliveryRequest.State.READY
                        && LINK.equals(item.link())));

        // Link propagation touches only pending items for the exact clip.
        var other = DeliveryRequest.capture(OTHER_VIDEO, DeliveryChannel.EMAIL,
                "other@example.com", CONSENT);
        var propagated = DeliveryRequest.associatePendingForVideo(
                List.of(qr, other, manual), VIDEO, LINK);
        check(propagated.get(0).state() == DeliveryRequest.State.READY);
        check(propagated.get(1).state() == DeliveryRequest.State.PENDING_LINK);
        check(propagated.get(2).state() == DeliveryRequest.State.READY);
        var again = DeliveryRequest.associatePendingForVideo(propagated, VIDEO, LINK);
        check(again.equals(propagated));

        reject(() -> new DeliveryRequest.RegisteredRecipient(
                DeliveryChannel.QR, "", CONSENT));
        reject(() -> new DeliveryRequest.RegisteredRecipient(
                DeliveryChannel.EMAIL, "not-an-email", CONSENT));
        System.out.println("QrRegistrationTest OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("QR registration invariant");
    }

    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("invalid input accepted"); }
        catch (IllegalArgumentException | IllegalStateException expected) { }
    }
}
