package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.List;

/**
 * Slice 3 of issue #93: associate a captured Photos share link with the
 * exact BeatDrop clip whose backup finished, for the recipient numbers
 * already captured in the delivery queue.
 *
 * <p>Association is exact-Uri only and fail-closed: the backup event
 * must carry a media key, must not be locked-folder or local-private,
 * and must match the clip Uri of pending queue items. Zero pending
 * items, a non-Photos link, or a conflicting link already associated
 * with the same clip changes nothing and reports why. No sending
 * happens here; ready items flow through the existing queue, channel
 * and approval code unchanged.
 */
final class PhotosLinkAssociation {
    enum Outcome {
        ASSOCIATED, NO_PENDING_ITEMS, EVENT_NOT_ELIGIBLE,
        LINK_NOT_PHOTOS, CONFLICTING_LINK
    }

    record Result(Outcome outcome, List<DeliveryRequest.Item> items, int associated) {}

    private PhotosLinkAssociation() {}

    static Result associate(List<DeliveryRequest.Item> items,
            PhotosBackupEvent event, PhotosLinkCapture capture) {
        List<DeliveryRequest.Item> unchanged = List.copyOf(items);
        if (event == null || capture == null || !event.mediaKeyPresent()
                || event.inLockedFolder() || event.localPrivateMedia()
                || event.contentUri().isEmpty()) {
            return new Result(Outcome.EVENT_NOT_ELIGIBLE, unchanged, 0);
        }
        try {
            if (DeliveryLink.validate(capture.shortUrl()).kind()
                    != DeliveryLink.Kind.PHOTOS) {
                return new Result(Outcome.LINK_NOT_PHOTOS, unchanged, 0);
            }
        } catch (IllegalArgumentException invalid) {
            return new Result(Outcome.LINK_NOT_PHOTOS, unchanged, 0);
        }
        // A different link already bound to this clip is ambiguity:
        // never replace it, never associate a second one.
        for (DeliveryRequest.Item item : items) {
            if (event.matchesClip(item.video()) && item.link() != null
                    && !item.link().equals(capture.shortUrl())
                    && item.state() != DeliveryRequest.State.CANCELLED) {
                return new Result(Outcome.CONFLICTING_LINK, unchanged, 0);
            }
        }
        List<DeliveryRequest.Item> next = new ArrayList<>(items);
        int associated = 0;
        for (int i = 0; i < next.size(); i++) {
            DeliveryRequest.Item item = next.get(i);
            if (item.state() == DeliveryRequest.State.PENDING_LINK
                    && event.matchesClip(item.video())) {
                next.set(i, DeliveryRequest.associateLink(item, capture.shortUrl()));
                associated++;
            }
        }
        if (associated == 0) {
            return new Result(Outcome.NO_PENDING_ITEMS, unchanged, 0);
        }
        return new Result(Outcome.ASSOCIATED, List.copyOf(next), associated);
    }
}
