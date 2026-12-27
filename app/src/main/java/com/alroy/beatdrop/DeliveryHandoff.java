package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Owner-mediated handoff file for the owner's personal agent. BeatDrop has
 * no network permission: the owner exports this JSON through the share sheet
 * or a file picker into their Drive ready folder, and imports a status file
 * back. Export contains recipient identifiers, so the UI warns before
 * sharing. Unknown status ids are ignored and reported, never guessed.
 */
final class DeliveryHandoff {
    static final int VERSION = 1;
    static final String QUEUE_KIND = "beatdrop-delivery-queue";
    static final String STATUS_KIND = "beatdrop-delivery-status";

    private DeliveryHandoff() {}

    record ImportResult(List<DeliveryRequest.Item> items, int applied,
            List<String> unknownIds, int ignored) {}

    static String exportJson(List<DeliveryRequest.Item> items, long exportedAtMillis) {
        List<Object> rows = new ArrayList<>();
        for (DeliveryRequest.Item item : items) {
            if (item.state() == DeliveryRequest.State.SENT
                    || item.state() == DeliveryRequest.State.FAILED
                    || item.state() == DeliveryRequest.State.CANCELLED) continue;
            Map<String, Object> row = DeliveryQueueCodec.row(item);
            row.put("driveFileId", driveFileId(item.link()));
            rows.add(row);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", (long) VERSION);
        root.put("kind", QUEUE_KIND);
        root.put("exportedAt", exportedAtMillis);
        root.put("items", rows);
        return DeliveryJson.write(root);
    }

    /**
     * Automatic Muse transfer payload (#57): applying the just-confirmed
     * link to every pending item for that clip, keep only READY items
     * Muse can act on (Instagram/email; WhatsApp surfaces as a draft).
     * QR anchors are excluded: their registered recipients are the
     * transferable items. Nothing here sends to a recipient.
     */
    static java.util.List<DeliveryRequest.Item> readyForTransfer(
            java.util.List<DeliveryRequest.Item> items, String video, String link) {
        return DeliveryRequest.associatePendingForVideo(items, video, link).stream()
                .filter(item -> item.state() == DeliveryRequest.State.READY)
                .filter(item -> item.channel() != DeliveryChannel.QR)
                .toList();
    }

    static String transferJson(java.util.List<DeliveryRequest.Item> items,
            String video, String link, long exportedAtMillis) {
        return exportJson(readyForTransfer(items, video, link), exportedAtMillis);
    }

    static String driveFileId(String link) {
        if (link == null) return null;
        try {
            if (DeliveryLink.validate(link).kind() != DeliveryLink.Kind.DRIVE) return null;
        } catch (IllegalArgumentException e) {
            return null;
        }
        java.util.regex.Matcher file = java.util.regex.Pattern
                .compile("/file/d/([A-Za-z0-9_-]{10,})/").matcher(link);
        if (file.find()) return file.group(1);
        java.util.regex.Matcher open = java.util.regex.Pattern
                .compile("[?&]id=([A-Za-z0-9_-]{10,})").matcher(link);
        return open.find() ? open.group(1) : null;
    }

    /** Parses the whole status file first; malformed input applies nothing. */
    static ImportResult applyStatus(List<DeliveryRequest.Item> items, String raw) {
        Map<String, Object> root = DeliveryQueueCodec.object(
                DeliveryJson.parse(raw), "status file");
        if (!Long.valueOf(VERSION).equals(root.get("version"))
                || !STATUS_KIND.equals(root.get("kind")))
            throw new IllegalArgumentException("Unsupported status file");
        List<String[]> results = new ArrayList<>();
        Map<String, String> outcomesById = new LinkedHashMap<>();
        for (Object entry : DeliveryQueueCodec.array(root.get("results"), "results")) {
            Map<String, Object> row = DeliveryQueueCodec.object(entry, "status result");
            String outcome = DeliveryQueueCodec.string(row, "outcome");
            if (!outcome.equals("sent") && !outcome.equals("review_required")
                    && !outcome.equals("failed"))
                throw new IllegalArgumentException("Unknown outcome " + outcome);
            String id = DeliveryQueueCodec.string(row, "id");
            String earlier = outcomesById.putIfAbsent(id, outcome);
            if (earlier != null && !earlier.equals(outcome))
                throw new IllegalArgumentException("Conflicting outcomes in status file");
            results.add(new String[]{id, outcome});
        }

        List<DeliveryRequest.Item> next = new ArrayList<>(items);
        List<String> unknown = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int applied = 0;
        int ignored = 0;
        for (String[] result : results) {
            String id = result[0];
            if (!seen.add(id)) { ignored++; continue; }
            int index = -1;
            for (int i = 0; i < next.size(); i++)
                if (next.get(i).id().equals(id)) index = i;
            if (index < 0) { unknown.add(id); continue; }
            DeliveryRequest.Item updated = transition(next.get(index), result[1]);
            if (updated == null) { ignored++; continue; }
            next.set(index, updated);
            applied++;
        }
        return new ImportResult(List.copyOf(next), applied, List.copyOf(unknown), ignored);
    }

    private static DeliveryRequest.Item transition(DeliveryRequest.Item item, String outcome) {
        return switch (item.state()) {
            case READY -> switch (outcome) {
                case "sent" -> DeliveryRequest.confirmOutcome(
                        DeliveryRequest.beginApproval(item), true);
                case "review_required" -> DeliveryRequest.outcomeUnknown(
                        DeliveryRequest.beginApproval(item));
                default -> DeliveryRequest.confirmOutcome(
                        DeliveryRequest.beginApproval(item), false);
            };
            case AWAITING_APPROVAL -> switch (outcome) {
                case "sent" -> DeliveryRequest.confirmOutcome(item, true);
                case "review_required" -> DeliveryRequest.outcomeUnknown(item);
                default -> DeliveryRequest.confirmOutcome(item, false);
            };
            case REVIEW_REQUIRED -> switch (outcome) {
                case "sent" -> DeliveryRequest.reconcile(item, true);
                case "failed" -> item.with(item.link(), DeliveryRequest.State.FAILED);
                default -> null;
            };
            case PENDING_LINK, SENT, FAILED, CANCELLED -> null;
        };
    }
}
