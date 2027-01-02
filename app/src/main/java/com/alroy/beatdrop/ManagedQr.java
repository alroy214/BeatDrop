package com.alroy.beatdrop;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Base64;

/** State of the remote QR, intentionally separate from #56's local delivery state. */
final class ManagedQr {
    /**
     * Preview resolver deployment: Firebase Hosting + Firestore on the
     * free Spark plan (resolver/firebase, project beatdrop-qr). The
     * origin stays editable in the setup dialog for self-hosting; Stable
     * has no INTERNET permission and never reaches this code. The web
     * API key is a public project identifier, not a secret; access is
     * enforced by firestore.rules.
     */
    static final String DEFAULT_ORIGIN = "https://beatdrop.web.app";
    static final String LEGACY_FIREBASE_ORIGIN = "https://beatdrop-qr.web.app";
    static final String FIREBASE_PROJECT = "beatdrop-qr";
    static final String FIREBASE_API_KEY = "AIzaSyBbbLiFNfmYcFEqezAVVUMwRQ4pyJWBWzE";
    static boolean firebase(String origin) {
        return DEFAULT_ORIGIN.equals(origin) || LEGACY_FIREBASE_ORIGIN.equals(origin);
    }
    private static String recipientPath(String origin) {
        return DEFAULT_ORIGIN.equals(origin) ? "/qr/" : "/v/";
    }
    enum State { UNCONFIRMED, PENDING, PUBLICATION_PENDING, READY, REVOCATION_PENDING, REVOKED }
    enum Action { RESERVE, PUBLISH, REVOKE }
    record Entry(String origin, String token, String owner, State state,
            String publicKey, String privateKey) {
        Entry {
            origin = trustedOrigin(origin);
            if (!token.matches("[A-Za-z0-9_-]{43}") || !owner.matches("[A-Za-z0-9_-]{43}")
                    || token.equals(owner)) throw new IllegalArgumentException("Invalid QR capability");
            if (publicKey == null) publicKey = "";
            if (privateKey == null) privateKey = "";
            if (publicKey.isEmpty() != privateKey.isEmpty()
                    || (!publicKey.isEmpty() && !QrRegistrationCrypto.isPublicKey(publicKey)))
                throw new IllegalArgumentException("Invalid QR registration key");
        }
        /** Legacy contact-free entries created before registration keys. */
        Entry(String origin, String token, String owner, State state) {
            this(origin, token, owner, state, "", "");
        }
        boolean registration() { return !publicKey.isEmpty(); }
        Entry state(State next) { return new Entry(origin, token, owner, next, publicKey, privateKey); }
        String previewUrl() { return origin + recipientPath(origin) + token; }
        String recipientUrl() {
            if (state != State.PENDING && state != State.READY)
                throw new IllegalStateException("No confirmed QR to show");
            return origin + recipientPath(origin) + token;
        }
    }
    private ManagedQr() {}
    static Entry create(String origin) {
        SecureRandom random = new SecureRandom();
        byte[] token = new byte[32];
        byte[] owner = new byte[32];
        random.nextBytes(token);
        random.nextBytes(owner);
        var codec = Base64.getUrlEncoder().withoutPadding();
        var keys = QrRegistrationCrypto.generate();
        return new Entry(origin, codec.encodeToString(token), codec.encodeToString(owner),
                State.UNCONFIRMED, keys.publicKey(), keys.privateKey());
    }
    static String trustedOrigin(String value) {
        URI uri = URI.create(value.trim());
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getPort() != -1
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !uri.getRawPath().matches("/?"))
            throw new IllegalArgumentException("Use a trusted HTTPS origin without a path");
        return "https://" + uri.getHost();
    }
    static String providerLink(String value) {
        var link = DeliveryLink.validate(value);
        if (link.kind() == DeliveryLink.Kind.RESOLVER)
            throw new IllegalArgumentException("Cannot redirect to another resolver");
        if (link.kind() == DeliveryLink.Kind.PHOTOS) return link.url();
        URI raw = URI.create(link.url());
        String id = raw.getPath().equals("/open") ? raw.getRawQuery().substring(3)
                : raw.getPath().split("/")[3];
        if (!id.matches("[A-Za-z0-9_-]{10,200}"))
            throw new IllegalArgumentException("Invalid Drive file id");
        String suffix = "";
        if (raw.getRawQuery() != null) {
            for (String pair : raw.getRawQuery().split("&")) {
                if (pair.startsWith("resourcekey=")) suffix = "?" + pair;
            }
        }
        return "https://drive.google.com/file/d/" + id + "/view" + suffix;
    }
    static Entry beginPublish(Entry entry) {
        if (entry.state != State.PENDING && entry.state != State.PUBLICATION_PENDING)
            throw new IllegalStateException("Only reserved QR can publish");
        return entry.state(State.PUBLICATION_PENDING);
    }
    static Entry beginRevoke(Entry entry) {
        if (entry.state == State.REVOKED) return entry;
        return entry.state(State.REVOCATION_PENDING);
    }
    /**
     * modeConfirmed is the resolver echoing this entry's mode back:
     * registration:true for registration QRs, qrOnly:true for legacy
     * contact-free ones. A response without it is never trusted.
     */
    static Entry acknowledge(Entry entry, Action action, boolean affirmative, boolean modeConfirmed) {
        if (!affirmative || !modeConfirmed) throw new IllegalStateException("Unconfirmed resolver response");
        return switch (action) {
            case RESERVE -> {
                if (entry.state != State.UNCONFIRMED) throw new IllegalStateException("Unexpected reservation");
                yield entry.state(State.PENDING);
            }
            case PUBLISH -> {
                if (entry.state != State.PUBLICATION_PENDING)
                    throw new IllegalStateException("Unexpected publication");
                yield entry.state(State.READY);
            }
            case REVOKE -> {
                if (entry.state != State.REVOCATION_PENDING)
                    throw new IllegalStateException("Unexpected revocation");
                yield entry.state(State.REVOKED);
            }
        };
    }
}
