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
            JSONObject json = new JSONObject().put("origin", entry.origin()).put("token", entry.token())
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
    java.util.List<DeliveryRequest.RegisteredRecipient> registrations(String id)
            throws IOException, JSONException {
        ManagedQr.Entry entry = requireEntry(id);
        if (!entry.registration()) return java.util.List.of();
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
