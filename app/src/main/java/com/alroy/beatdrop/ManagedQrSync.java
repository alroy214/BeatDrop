package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/** No provider credentials, local clip identifiers, contact data, or provider calls leave this client. */
final class ManagedQrSync {
    private final SharedPreferences preferences;

    ManagedQrSync(Context context) {
        preferences = context.getSharedPreferences("managed_qr_v1", Context.MODE_PRIVATE);
    }

    ManagedQr.Entry get(String id) {
        String raw = preferences.getString("qr:" + id, null);
        if (raw == null) return null;
        try {
            JSONObject json = new JSONObject(raw);
            return new ManagedQr.Entry(json.getString("origin"), json.getString("token"),
                    json.getString("owner"), ManagedQr.State.valueOf(json.getString("state")),
                    json.optString("publicKey", ""), json.optString("privateKey", ""));
        } catch (JSONException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot read managed QR", e);
        }
    }

    ManagedQr.Entry create(String id, String origin, String key) {
        ManagedQr.Entry previous = get(id);
        validateKey(key);
        if (previous != null) return previous;
        ManagedQr.Entry entry = ManagedQr.create(origin);
        save(id, entry);
        return entry;
    }

    /** Empty means the public Preview resolver, which needs no creation key. */
    static void validateKey(String key) {
        if (!key.isEmpty() && !key.matches("[A-Za-z0-9_-]{32,256}"))
            throw new IllegalArgumentException("Invalid creation key");
    }

    private void save(String id, ManagedQr.Entry entry) {
        save(id, entry, null);
    }

    private void save(String id, ManagedQr.Entry entry, String approvedLink) {
        try {
            String existing = preferences.getString("qr:" + id, null);
            JSONObject json = (existing == null ? new JSONObject() : new JSONObject(existing))
                    .put("origin", entry.origin()).put("token", entry.token())
                    .put("owner", entry.owner()).put("state", entry.state().name())
                    .put("publicKey", entry.publicKey()).put("privateKey", entry.privateKey());
            if (approvedLink != null) json.put("approvedLink", approvedLink);
            if (!preferences.edit().putString("qr:" + id, json.toString()).commit())
                throw new IOException("Cannot save managed QR");
        } catch (JSONException | IOException e) {
            throw new IllegalStateException("Cannot save managed QR", e);
        }
    }

    private String approvedLink(String id) throws JSONException {
        String raw = preferences.getString("qr:" + id, null);
        return raw == null ? "" : new JSONObject(raw).optString("approvedLink", "");
    }

    void markPublish(String id, String input) {
        String link = ManagedQr.providerLink(input);
        ManagedQr.Entry entry = ManagedQr.beginPublish(requireEntry(id));
        try {
            String existing = approvedLink(id);
            if (!existing.isEmpty() && !existing.equals(link)) {
                throw new IllegalStateException("Cannot replace an approved QR link");
            }
        } catch (JSONException e) {
            throw new IllegalStateException("Cannot read QR publication approval", e);
        }
        save(id, entry, link);
    }

    void markRevoke(String id) {
        save(id, ManagedQr.beginRevoke(requireEntry(id)));
    }

    private ManagedQr.Entry requireEntry(String id) {
        ManagedQr.Entry entry = get(id);
        if (entry == null) throw new IllegalStateException("No managed QR");
        return entry;
    }

    ManagedQr.Entry resumeApproved(String id, ManagedQr.Action action) throws IOException, JSONException {
        return switch (action) {
            case PUBLISH -> {
                String link = approvedLink(id);
                if (link.isEmpty()) throw new IllegalStateException("QR needs explicit link approval");
                yield perform(id, ManagedQr.Action.PUBLISH, link);
            }
            case REVOKE -> perform(id, action, "");
            case RESERVE -> throw new IllegalStateException("QR reservation requires explicit input");
        };
    }

    ManagedQr.Entry perform(String id, ManagedQr.Action action, String input)
            throws IOException, JSONException {
        ManagedQr.Entry entry = requireEntry(id);
        switch (action) {
            case RESERVE -> {
                validateKey(input);
                if (entry.state() != ManagedQr.State.UNCONFIRMED) throw new IllegalStateException();
            }
            case PUBLISH -> {
                if (entry.state() != ManagedQr.State.PUBLICATION_PENDING)
                    throw new IllegalStateException();
            }
            case REVOKE -> {
                if (entry.state() != ManagedQr.State.REVOCATION_PENDING) throw new IllegalStateException();
            }
        }
        if (ManagedQr.firebase(entry.origin())) return performFirestore(id, entry, action, input);
        JSONObject result;
        String route = switch (action) {
            case RESERVE -> entry.registration() ? "reserve" : "reserve-qr";
            case PUBLISH -> "publish";
            case REVOKE -> "revoke";
        };
        JSONObject json = new JSONObject();
        if (action == ManagedQr.Action.RESERVE && entry.registration()) {
            json.put("publicKey", entry.publicKey());
        }
        if (action == ManagedQr.Action.PUBLISH) {
            String link = ManagedQr.providerLink(input);
            if (!link.equals(approvedLink(id))) throw new IllegalStateException("QR link was not approved");
            json.put("link", link);
        }
        result = request(entry, route, json,
                action == ManagedQr.Action.RESERVE && !input.isEmpty() ? input : null);
        String expected = switch (action) {
            case RESERVE -> "reserved";
            case PUBLISH -> "ready";
            case REVOKE -> "revoked";
        };
        if (action == ManagedQr.Action.REVOKE && Boolean.TRUE.equals(result.opt("revoked"))) {
            // The write response alone does not identify contact-free mode.
            result = request(entry, "owner", null, null);
        }
        if (!entry.equals(requireEntry(id))) throw new IllegalStateException("Managed QR changed");
        boolean modeConfirmed = entry.registration()
                ? Boolean.TRUE.equals(result.opt("registration"))
                : Boolean.TRUE.equals(result.opt("qrOnly"));
        ManagedQr.Entry updated = ManagedQr.acknowledge(entry, action,
                Boolean.TRUE.equals(result.opt(expected)), modeConfirmed);
        save(id, updated);
        return updated;
    }

    /**
     * Fetches recipient registrations for a reserved QR and decrypts them
     * on-device. Individual undecryptable or non-consenting entries are
     * skipped: anyone with the QR can post ciphertext, so one bad entry
     * must not block the rest.
     */
    // QR was reserved before the video link existed: as soon as a link is
    // known, publish it to that same QR without waiting for the Queue tab.
    ManagedQr.Entry publishReservedLink(String id, String link) throws IOException, JSONException {
        if (link == null || link.isBlank()) return get(id);
        ManagedQr.Entry entry = get(id);
        if (entry == null) return null;
        if (entry.state() == ManagedQr.State.READY
                || entry.state() == ManagedQr.State.REVOKED
                || entry.state() == ManagedQr.State.REVOCATION_PENDING) return entry;
        if (entry.state() == ManagedQr.State.PENDING) markPublish(id, link);
        return resumeApproved(id, ManagedQr.Action.PUBLISH);
    }

    static int publishReservedLinksForVideo(android.content.Context context,
            String videoId, String link) {
        if (videoId == null || link == null || link.isBlank()) return 0;
        ManagedQrSync sync = new ManagedQrSync(context); int published = 0;
        for (DeliveryRequest.Item item : new DeliveryStore(context).read()) {
            if (!videoId.equals(item.video())) continue;
            try { ManagedQr.Entry e = sync.publishReservedLink(item.id(), link);
                if (e != null && e.state() == ManagedQr.State.READY) published++;
            } catch (IOException | JSONException ignored) { /* next link-ready/resume retries */ }
        } return published;
    }

    java.util.List<DeliveryRequest.RegisteredRecipient> registrations(String id)
            throws IOException, JSONException {
        ManagedQr.Entry entry = requireEntry(id);
        if (!entry.registration()) return java.util.List.of();
        if (ManagedQr.firebase(entry.origin())) return firestoreRegistrations(id, entry);
        JSONObject result = request(entry, "owner", null, null);
        if (!Boolean.TRUE.equals(result.opt("registration")))
            throw new IOException("Resolver did not confirm registration mode");
        org.json.JSONArray rows = result.optJSONArray("registrations");
        java.util.List<DeliveryRequest.RegisteredRecipient> registrations =
                new java.util.ArrayList<>();
        if (rows == null) return registrations;
        for (int i = 0; i < rows.length() && i < 50; i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            try {
                String plaintext = QrRegistrationCrypto.decrypt(entry.privateKey(), entry.token(),
                        row.getString("ephemeralKey"), row.getString("iv"),
                        row.getString("ciphertext"));
                JSONObject payload = new JSONObject(plaintext);
                if (!payload.optBoolean("consent")) continue;
                DeliveryChannel channel = switch (payload.optString("channel")) {
                    case "whatsapp" -> DeliveryChannel.WHATSAPP_DRAFT;
                    case "instagram" -> DeliveryChannel.INSTAGRAM;
                    case "email" -> DeliveryChannel.EMAIL;
                    default -> null;
                };
                if (channel == null) continue;
                long consent = payload.optLong("consentEpochMillis", 0);
                if (consent <= 0) consent = row.optLong("receivedAt", 0);
                if (consent <= 0) continue;
                registrations.add(new DeliveryRequest.RegisteredRecipient(
                        channel, channel.normalizeIdentifier(payload.getString("identifier")),
                        consent));
            } catch (JSONException | IllegalArgumentException | IllegalStateException ignored) {
                // Skip this entry; see method comment.
            }
        }
        return registrations;
    }

    // ---- Firestore transport (default origin, Spark plan, no server) ----
    // Owner identity is a Firebase anonymous-auth uid kept on-device;
    // firestore.rules only lets that uid publish/revoke/pull. The web
    // API key identifies the project; it is not a credential.

    private String[] firebaseAuth() throws IOException, JSONException {
        String refresh = preferences.getString("firebaseRefresh", "");
        String uid = preferences.getString("firebaseUid", "");
        if (!refresh.isEmpty()) {
            try {
                JSONObject body = new JSONObject().put("grant_type", "refresh_token")
                        .put("refresh_token", refresh);
                JSONObject result = httpJson("https://securetoken.googleapis.com/v1/token?key="
                        + ManagedQr.FIREBASE_API_KEY, "POST", body, null, true);
                return new String[]{result.getString("access_token"),
                        result.optString("user_id", uid)};
            } catch (IOException | JSONException ignored) {
                // Fall through to a fresh anonymous identity. QRs reserved
                // under the old uid can no longer be published/revoked;
                // they expire within seven days.
            }
        }
        JSONObject result = httpJson(
                "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key="
                        + ManagedQr.FIREBASE_API_KEY, "POST",
                new JSONObject().put("returnSecureToken", true), null, false);
        uid = result.getString("localId");
        if (!preferences.edit().putString("firebaseUid", uid)
                .putString("firebaseRefresh", result.getString("refreshToken")).commit())
            throw new IOException("Cannot save Firebase identity");
        return new String[]{result.getString("idToken"), uid};
    }

    private static String firestoreDoc(String path) {
        return "https://firestore.googleapis.com/v1/projects/" + ManagedQr.FIREBASE_PROJECT
                + "/databases/(default)/documents/" + path;
    }

    private static String tokenHash(String token) throws IOException {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static JSONObject field(String value) throws JSONException {
        return new JSONObject().put("stringValue", value);
    }

    private static JSONObject timeField(String iso) throws JSONException {
        return new JSONObject().put("timestampValue", iso);
    }

    private ManagedQr.Entry performFirestore(String id, ManagedQr.Entry entry,
            ManagedQr.Action action, String input) throws IOException, JSONException {
        if (!entry.registration()) throw new IllegalStateException("Firestore QR needs a key");
        String[] auth = firebaseAuth();
        String hash = tokenHash(entry.token());
        String doc = firestoreDoc("qr/" + hash);
        JSONObject fields;
        String expectedState;
        if (action == ManagedQr.Action.RESERVE) {
            java.time.Instant now = java.time.Instant.now();
            String created = now.toString();
            String expires = now.plus(java.time.Duration.ofDays(7).minusHours(1)).toString();
            fields = new JSONObject()
                    .put("ownerUid", field(auth[1]))
                    .put("publicKey", field(entry.publicKey()))
                    .put("state", field("reserved"))
                    .put("createdAt", timeField(created))
                    .put("expiresAt", timeField(expires));
            try {
                httpJson(firestoreDoc("qr") + "?documentId=" + hash, "POST",
                        new JSONObject().put("fields", fields), auth[0], false);
            } catch (IOException e) {
                // Idempotent retry: an existing doc of ours in reserved
                // state is the same reservation.
                JSONObject existing = httpJson(doc, "GET", null, auth[0], false);
                JSONObject f = existing.getJSONObject("fields");
                if (!auth[1].equals(f.getJSONObject("ownerUid").optString("stringValue"))
                        || !entry.publicKey().equals(
                                f.getJSONObject("publicKey").optString("stringValue"))
                        || !"reserved".equals(f.getJSONObject("state").optString("stringValue")))
                    throw e;
                created = f.getJSONObject("createdAt").getString("timestampValue");
                expires = f.getJSONObject("expiresAt").getString("timestampValue");
            }
            String raw = preferences.getString("qr:" + id, null);
            JSONObject json = new JSONObject(raw).put("fsCreatedAt", created)
                    .put("fsExpiresAt", expires);
            if (!preferences.edit().putString("qr:" + id, json.toString()).commit())
                throw new IOException("Cannot save QR timestamps");
            expectedState = "reserved";
        } else {
            JSONObject current = httpJson(doc, "GET", null, auth[0], false)
                    .getJSONObject("fields");
            if (!auth[1].equals(current.getJSONObject("ownerUid").optString("stringValue"))
                    || !entry.publicKey().equals(
                            current.getJSONObject("publicKey").optString("stringValue")))
                throw new IOException("QR belongs to another install identity");
            fields = new JSONObject()
                    .put("ownerUid", current.getJSONObject("ownerUid"))
                    .put("publicKey", current.getJSONObject("publicKey"))
                    .put("createdAt", current.getJSONObject("createdAt"))
                    .put("expiresAt", current.getJSONObject("expiresAt"));
            if (action == ManagedQr.Action.PUBLISH) {
                String link = ManagedQr.providerLink(input);
                if (!link.equals(approvedLink(id)))
                    throw new IllegalStateException("QR link was not approved");
                fields.put("state", field("ready")).put("link", field(link));
                expectedState = "ready";
            } else {
                fields.put("state", field("revoked"));
                expectedState = "revoked";
            }
            StringBuilder mask = new StringBuilder();
            for (java.util.Iterator<String> keys = fields.keys(); keys.hasNext();) {
                if (mask.length() > 0) mask.append('&');
                mask.append("updateMask.fieldPaths=").append(keys.next());
            }
            // Revoke must also drop the link field, which the mask does
            // by naming it without providing a value.
            if (action == ManagedQr.Action.REVOKE) mask.append("&updateMask.fieldPaths=link");
            httpJson(doc + "?" + mask, "PATCH",
                    new JSONObject().put("fields", fields), auth[0], false);
            if (action == ManagedQr.Action.REVOKE) deleteRegistrations(hash, auth[0]);
        }
        JSONObject readBack = httpJson(doc, "GET", null, auth[0], false)
                .getJSONObject("fields");
        boolean confirmed = expectedState.equals(
                readBack.getJSONObject("state").optString("stringValue"))
                && entry.publicKey().equals(
                        readBack.getJSONObject("publicKey").optString("stringValue"));
        if (!entry.equals(requireEntry(id))) throw new IllegalStateException("Managed QR changed");
        ManagedQr.Entry updated = ManagedQr.acknowledge(entry, action, confirmed, confirmed);
        save(id, updated);
        if (action == ManagedQr.Action.REVOKE && confirmed) {
            // App-side cleanup: Spark has no Firestore TTL without
            // billing, so a revoked QR doc is deleted here instead of
            // waiting for expiry. Best effort: the doc is already
            // revoked and its registrations deleted above, and rules
            // deny access past expiresAt either way.
            try {
                httpJson(doc, "DELETE", null, auth[0], false);
            } catch (IOException | JSONException ignored) {
                // Revocation is confirmed; expiry denial is the backstop.
            }
        }
        return updated;
    }

    private boolean expired(String id) {
        String raw = preferences.getString("qr:" + id, null);
        if (raw == null) return false;
        try {
            String expires = new JSONObject(raw).optString("fsExpiresAt", "");
            return !expires.isEmpty()
                    && !java.time.Instant.parse(expires).isAfter(java.time.Instant.now());
        } catch (JSONException | java.time.format.DateTimeParseException e) {
            return false;
        }
    }

    private void deleteRegistrations(String hash, String idToken)
            throws IOException, JSONException {
        JSONObject list = httpJson(firestoreDoc("qr/" + hash + "/registrations")
                + "?pageSize=100", "GET", null, idToken, false);
        org.json.JSONArray docs = list.optJSONArray("documents");
        if (docs == null) return;
        for (int i = 0; i < docs.length(); i++) {
            String name = docs.getJSONObject(i).getString("name");
            httpJson("https://firestore.googleapis.com/v1/" + name, "DELETE",
                    null, idToken, false);
        }
    }

    private java.util.List<DeliveryRequest.RegisteredRecipient> firestoreRegistrations(
            String id, ManagedQr.Entry entry) throws IOException, JSONException {
        String[] auth = firebaseAuth();
        String hash = tokenHash(entry.token());
        if (expired(id)) {
            // App-side cleanup on pull: Spark cannot enable Firestore
            // TTL without billing, so an expired QR and any leftover
            // registrations are deleted here. Rules already deny all
            // recipient access past expiresAt; this only removes the
            // ciphertext docs. Best effort, pull returns empty either way.
            try {
                deleteRegistrations(hash, auth[0]);
                httpJson(firestoreDoc("qr/" + hash), "DELETE", null, auth[0], false);
            } catch (IOException | JSONException ignored) {
                // Expiry denial in rules is the backstop.
            }
            return java.util.List.of();
        }
        JSONObject list = httpJson(firestoreDoc("qr/" + hash + "/registrations")
                + "?pageSize=100", "GET", null, auth[0], false);
        org.json.JSONArray docs = list.optJSONArray("documents");
        java.util.List<DeliveryRequest.RegisteredRecipient> registrations =
                new java.util.ArrayList<>();
        if (docs == null) return registrations;
        for (int i = 0; i < docs.length() && i < 50; i++) {
            try {
                JSONObject f = docs.getJSONObject(i).getJSONObject("fields");
                String plaintext = QrRegistrationCrypto.decrypt(entry.privateKey(), entry.token(),
                        f.getJSONObject("ephemeralKey").getString("stringValue"),
                        f.getJSONObject("iv").getString("stringValue"),
                        f.getJSONObject("ciphertext").getString("stringValue"));
                JSONObject payload = new JSONObject(plaintext);
                if (!payload.optBoolean("consent")) continue;
                DeliveryChannel channel = switch (payload.optString("channel")) {
                    case "whatsapp" -> DeliveryChannel.WHATSAPP_DRAFT;
                    case "instagram" -> DeliveryChannel.INSTAGRAM;
                    case "email" -> DeliveryChannel.EMAIL;
                    default -> null;
                };
                if (channel == null) continue;
                long consent = payload.optLong("consentEpochMillis", 0);
                if (consent <= 0) {
                    String received = f.getJSONObject("receivedAt")
                            .optString("timestampValue", "");
                    if (!received.isEmpty())
                        consent = java.time.Instant.parse(received).toEpochMilli();
                }
                if (consent <= 0) continue;
                registrations.add(new DeliveryRequest.RegisteredRecipient(
                        channel, channel.normalizeIdentifier(payload.getString("identifier")),
                        consent));
            } catch (JSONException | IllegalArgumentException | IllegalStateException ignored) {
                // Skip undecryptable entries; anyone with the QR can post.
            }
        }
        return registrations;
    }

    private static JSONObject httpJson(String url, String method, JSONObject data,
            String bearer, boolean form) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestMethod(method);
        if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
        try {
            if (data != null) {
                connection.setDoOutput(true);
                String body;
                if (form) {
                    connection.setRequestProperty("Content-Type",
                            "application/x-www-form-urlencoded");
                    body = "grant_type=refresh_token&refresh_token="
                            + java.net.URLEncoder.encode(data.getString("refresh_token"),
                                    StandardCharsets.UTF_8.name());
                } else {
                    connection.setRequestProperty("Content-Type", "application/json");
                    body = data.toString();
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (var out = connection.getOutputStream()) { out.write(bytes); }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300)
                throw new IOException("Firestore request failed: " + code);
            try (var in = connection.getInputStream(); var out = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[4096];
                for (int n; (n = in.read(bytes)) != -1;) {
                    if (out.size() + n > 262144) throw new IOException("Unexpected response");
                    out.write(bytes, 0, n);
                }
                String text = out.toString(StandardCharsets.UTF_8.name());
                return text.isEmpty() ? new JSONObject() : new JSONObject(text);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject request(ManagedQr.Entry entry, String route, JSONObject data, String createKey)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                entry.origin() + "/api/" + route + "/" + entry.token()).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("X-BeatDrop-Owner", entry.owner());
        try {
            if (data != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                if (createKey != null) connection.setRequestProperty("X-BeatDrop-Create", createKey);
                byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (var out = connection.getOutputStream()) { out.write(bytes); }
            }
            if (connection.getResponseCode() != 200) throw new IOException("Resolver did not confirm request");
            try (var in = connection.getInputStream(); var out = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[2048];
                for (int n; (n = in.read(bytes)) != -1;) {
                    if (out.size() + n > 65536) throw new IOException("Unexpected resolver response");
                    out.write(bytes, 0, n);
                }
                return new JSONObject(out.toString(StandardCharsets.UTF_8.name()));
            }
        } finally {
            connection.disconnect();
        }
    }
}
