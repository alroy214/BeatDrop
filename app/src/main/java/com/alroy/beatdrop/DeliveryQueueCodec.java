package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Versioned queue persistence. v2 rows cover every channel; legacy v1 rows
 * (video/number/link/state, WhatsApp only) migrate in memory and are written
 * back as v2 by the store. Corrupt, duplicate or oversized data fails closed.
 */
final class DeliveryQueueCodec {
    static final int LIMIT = 500;
    static final int VERSION = 2;

    private DeliveryQueueCodec() {}

    record Decoded(List<DeliveryRequest.Item> items, boolean migrated) {}

    static String encode(List<DeliveryRequest.Item> items) {
        if (items.size() > LIMIT) throw new IllegalStateException("Queue full");
        List<Object> rows = new ArrayList<>();
        for (DeliveryRequest.Item item : items) rows.add(row(item));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", (long) VERSION);
        root.put("items", rows);
        return DeliveryJson.write(root);
    }

    static Map<String, Object> row(DeliveryRequest.Item item) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", item.id());
        row.put("video", item.video());
        row.put("channel", item.channel().name());
        row.put("identifier", item.identifier());
        row.put("consent", item.consentEpochMillis());
        row.put("link", item.link());
        row.put("state", item.state().name());
        row.put("attempts", (long) item.attempts());
        return row;
    }

    static Decoded decode(String raw) {
        Object parsed = DeliveryJson.parse(raw == null || raw.isBlank() ? "[]" : raw);
        if (parsed instanceof List<?> legacy) return new Decoded(legacyItems(legacy), true);
        Map<String, Object> root = object(parsed, "queue");
        if (!Long.valueOf(VERSION).equals(root.get("version")))
            throw new IllegalArgumentException("Unsupported queue version");
        List<DeliveryRequest.Item> items = new ArrayList<>();
        for (Object entry : array(root.get("items"), "items")) items.add(item(entry));
        check(items);
        return new Decoded(List.copyOf(items), false);
    }

    static DeliveryRequest.Item item(Object entry) {
        Map<String, Object> row = object(entry, "queue item");
        return new DeliveryRequest.Item(
                string(row, "id"), string(row, "video"),
                DeliveryChannel.valueOf(string(row, "channel")),
                string(row, "identifier"), number(row, "consent"),
                nullableString(row, "link"),
                DeliveryRequest.State.valueOf(string(row, "state")),
                Math.toIntExact(number(row, "attempts")));
    }

    private static List<DeliveryRequest.Item> legacyItems(List<?> rows) {
        List<DeliveryRequest.Item> items = new ArrayList<>();
        for (Object entry : rows) {
            Map<String, Object> row = object(entry, "legacy queue item");
            String video = string(row, "video");
            String number = "+" + WhatsAppRecipient.digits(string(row, "number"));
            String link = PhotosLink.validate(string(row, "link"));
            DeliveryRequest.State state = switch (string(row, "state")) {
                case "READY" -> DeliveryRequest.State.READY;
                case "REVIEW_REQUIRED" -> DeliveryRequest.State.REVIEW_REQUIRED;
                case "USER_CONFIRMED_SENT" -> DeliveryRequest.State.SENT;
                case "CANCELLED" -> DeliveryRequest.State.CANCELLED;
                default -> throw new IllegalArgumentException("Unknown legacy state");
            };
            // Legacy rows have no consent timestamp: 0 means unknown, and the
            // deterministic id keeps re-reads of unmigrated data stable.
            items.add(new DeliveryRequest.Item(
                    DeliveryRequest.legacyId(video, number), video,
                    DeliveryChannel.WHATSAPP_DRAFT, number, 0, link, state, 0));
        }
        check(items);
        return List.copyOf(items);
    }

    private static void check(List<DeliveryRequest.Item> items) {
        if (items.size() > LIMIT) throw new IllegalArgumentException("Queue too large");
        Set<String> ids = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (DeliveryRequest.Item item : items) {
            if (!ids.add(item.id()) || !keys.add(item.key()))
                throw new IllegalArgumentException("Duplicate queue item");
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value, String what) {
        if (!(value instanceof Map)) throw new IllegalArgumentException("Invalid " + what);
        return (Map<String, Object>) value;
    }

    static List<?> array(Object value, String what) {
        if (!(value instanceof List<?> list))
            throw new IllegalArgumentException("Invalid " + what);
        return list;
    }

    static String string(Map<String, Object> row, String field) {
        if (!(row.get(field) instanceof String value))
            throw new IllegalArgumentException("Missing " + field);
        return value;
    }

    static String nullableString(Map<String, Object> row, String field) {
        Object value = row.get(field);
        if (value != null && !(value instanceof String))
            throw new IllegalArgumentException("Invalid " + field);
        return (String) value;
    }

    static long number(Map<String, Object> row, String field) {
        if (!(row.get(field) instanceof Long value))
            throw new IllegalArgumentException("Missing " + field);
        return value;
    }
}
