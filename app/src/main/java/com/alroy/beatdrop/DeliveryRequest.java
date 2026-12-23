package com.alroy.beatdrop;

import java.util.Objects;
import java.util.UUID;

/**
 * One clip for one recipient on their chosen channel. A launch, export or
 * timeout can never attest a successful send: an unknown outcome stays in
 * REVIEW_REQUIRED until the owner reconciles it, and retry is explicit.
 */
final class DeliveryRequest {
    enum State {
        PENDING_LINK, READY, AWAITING_APPROVAL, SENT, REVIEW_REQUIRED, FAILED, CANCELLED
    }

    record Item(String id, String video, DeliveryChannel channel, String identifier,
            long consentEpochMillis, String link, State state, int attempts) {
        Item {
            if (id == null || !id.matches(
                    "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
                throw new IllegalArgumentException("Invalid item id");
            if (!VideoAttachment.isLocalVideo(video))
                throw new IllegalArgumentException("Invalid video");
            Objects.requireNonNull(channel);
            if (channel == DeliveryChannel.QR) QrIdentity.localPayload(id);
            identifier = channel.normalizeIdentifier(identifier);
            // Zero means unknown: only migrated legacy rows may carry it.
            if (consentEpochMillis < 0)
                throw new IllegalArgumentException("Invalid consent timestamp");
            if (attempts < 0) throw new IllegalArgumentException("Invalid attempt count");
            link = link == null || link.isBlank() ? null : DeliveryLink.validate(link).url();
            Objects.requireNonNull(state);
            if (state == State.PENDING_LINK && link != null)
                throw new IllegalArgumentException("Pending item cannot have a link");
            if (state != State.PENDING_LINK && state != State.CANCELLED && link == null)
                throw new IllegalArgumentException("Item past pending needs a link");
        }

        String key() { return video + "|" + channel.name() + "|" + identifier; }

        Item with(String nextLink, State next) {
            return new Item(id, video, channel, identifier, consentEpochMillis, nextLink,
                    next, attempts);
        }

        Item withAttempt(State next) {
            return new Item(id, video, channel, identifier, consentEpochMillis, link,
                    next, attempts + 1);
        }
    }

    private DeliveryRequest() {}

    static Item capture(String video, DeliveryChannel channel, String identifier,
            long consentEpochMillis) {
        return captureWithId(QrIdentity.create(), video, channel, identifier,
                consentEpochMillis);
    }

    /** Explicit id: QR items reuse the per-video QrIdentityStore identity. */
    static Item captureWithId(String id, String video, DeliveryChannel channel,
            String identifier, long consentEpochMillis) {
        if (consentEpochMillis <= 0)
            throw new IllegalArgumentException("Missing consent timestamp");
        return new Item(id, video, channel, identifier, consentEpochMillis, null,
                State.PENDING_LINK, 0);
    }

    /** Deterministic id for migrated legacy rows, stable across re-reads. */
    static String legacyId(String video, String number) {
        return UUID.nameUUIDFromBytes((video + "|" + number)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    /** Link association is explicit; a second link never replaces the first. */
    static Item associateLink(Item item, String link) {
        if (item.state() != State.PENDING_LINK)
            throw new IllegalStateException("Link already associated or item closed");
        if (link == null || link.isBlank())
            throw new IllegalArgumentException("Missing link");
        return item.with(link, State.READY);
    }

    /**
     * Associate a link with the single pending item for a clip. Zero or
     * multiple pending items is ambiguity: stop for review, change nothing.
     */
    static java.util.List<Item> associateLinkToPending(
            java.util.List<Item> items, String video, String link) {
        java.util.List<Item> pending = items.stream()
                .filter(item -> item.video().equals(video)
                        && item.state() == State.PENDING_LINK)
                .toList();
        if (pending.size() != 1)
            throw new IllegalStateException(
                    "Expected one pending item, found " + pending.size());
        Item updated = associateLink(pending.get(0), link);
        java.util.List<Item> next = new java.util.ArrayList<>(items);
        next.set(next.indexOf(pending.get(0)), updated);
        return java.util.List.copyOf(next);
    }

    /** A recipient who self-registered through a QR page (#6). */
    record RegisteredRecipient(DeliveryChannel channel, String identifier,
            long consentEpochMillis) {
        RegisteredRecipient {
            java.util.Objects.requireNonNull(channel);
            if (channel == DeliveryChannel.QR)
                throw new IllegalArgumentException("Registration needs a delivery channel");
            identifier = channel.normalizeIdentifier(identifier);
            if (consentEpochMillis <= 0)
                throw new IllegalArgumentException("Missing consent timestamp");
        }
    }

    /**
     * Merges QR self-registrations into the queue for one clip. Dedupe is
     * the queue key (video|channel|identifier), so re-fetching the same
     * registrations, or a recipient the owner also captured by hand,
     * never creates a second item. New items start READY when the clip
     * link is already known, otherwise PENDING_LINK like any capture;
     * sending still needs the normal per-item owner approval.
     */
    static java.util.List<Item> mergeRegistrations(java.util.List<Item> items, String video,
            java.util.List<RegisteredRecipient> registrations, String link) {
        java.util.List<Item> next = new java.util.ArrayList<>(items);
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Item item : items) keys.add(item.key());
        for (RegisteredRecipient registration : registrations) {
            Item captured = capture(video, registration.channel(),
                    registration.identifier(), registration.consentEpochMillis());
            if (!keys.add(captured.key())) continue;
            next.add(link == null ? captured : associateLink(captured, link));
        }
        return java.util.List.copyOf(next);
    }

    /**
     * Associates a confirmed clip link with every still-pending item for
     * that exact clip (the QR anchor, QR-registered recipients and manual
     * captures alike). Items for other clips and items already past
     * pending are untouched, so an approved send is never rewritten.
     */
    static java.util.List<Item> associatePendingForVideo(
            java.util.List<Item> items, String video, String link) {
        if (link == null || link.isBlank())
            throw new IllegalArgumentException("Missing link");
        java.util.List<Item> next = new java.util.ArrayList<>(items.size());
        for (Item item : items) {
            next.add(item.video().equals(video) && item.state() == State.PENDING_LINK
                    ? associateLink(item, link) : item);
        }
        return java.util.List.copyOf(next);
    }

    static Item beginApproval(Item item) {
        if (item.state() != State.READY)
            throw new IllegalStateException("Only a ready item can await approval");
        return item.withAttempt(State.AWAITING_APPROVAL);
    }

    /** The attempt never started (e.g. draft app unavailable): back to ready. */
    static Item abortApproval(Item item) {
        if (item.state() != State.AWAITING_APPROVAL)
            throw new IllegalStateException("No approved attempt outstanding");
        return item.with(item.link(), State.READY);
    }

    /** Only a provider-confirmed outcome may mark an item sent or failed. */
    static Item confirmOutcome(Item item, boolean sent) {
        if (item.state() != State.AWAITING_APPROVAL)
            throw new IllegalStateException("No approved attempt outstanding");
        return item.with(item.link(), sent ? State.SENT : State.FAILED);
    }

    static Item outcomeUnknown(Item item) {
        if (item.state() != State.AWAITING_APPROVAL)
            throw new IllegalStateException("No approved attempt outstanding");
        return item.with(item.link(), State.REVIEW_REQUIRED);
    }

    /** Owner reconciliation after review; retry returns to READY explicitly. */
    static Item reconcile(Item item, boolean sent) {
        if (item.state() != State.REVIEW_REQUIRED)
            throw new IllegalStateException("Nothing awaiting review");
        return item.with(item.link(), sent ? State.SENT : State.READY);
    }

    static Item cancel(Item item) {
        if (item.state() != State.PENDING_LINK && item.state() != State.READY)
            throw new IllegalStateException("Review or finish the attempt first");
        return item.with(item.link(), State.CANCELLED);
    }
}
