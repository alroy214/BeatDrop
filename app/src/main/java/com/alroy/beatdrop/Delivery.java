package com.alroy.beatdrop;

import java.util.Objects;

/** No external launch or timeout can attest a successful send. */
final class Delivery {
    enum State { READY, REVIEW_REQUIRED, USER_CONFIRMED_SENT, CANCELLED }
    record Item(String video, String number, String link, String message, State state) {
        Item(String video, String number, String link, State state) { this(video, number, link, link, state); }
        Item {
            if (!VideoAttachment.isLocalVideo(video)) throw new IllegalArgumentException("Invalid video");
            number = "+" + WhatsAppRecipient.digits(number);
            link = VideoDeliveryLink.validate(link);
            message = ShareMessage.validate(message, link);
            Objects.requireNonNull(state);
        }
        String key() { return video + "|" + number; }
        Item with(State next) { return new Item(video, number, link, message, next); }
    }
    private Delivery() {}
    static Item begin(Item item) {
        if (item.state() != State.READY) throw new IllegalStateException("Review required");
        return item.with(State.REVIEW_REQUIRED);
    }
    static Item reconcile(Item item, boolean sent) {
        if (item.state() != State.REVIEW_REQUIRED) throw new IllegalStateException("No outstanding attempt");
        return item.with(sent ? State.USER_CONFIRMED_SENT : State.READY);
    }
    static Item cancel(Item item) {
        if (item.state() != State.READY) throw new IllegalStateException("Review first");
        return item.with(State.CANCELLED);
    }
}
