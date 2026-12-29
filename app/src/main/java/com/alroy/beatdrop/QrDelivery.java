package com.alroy.beatdrop;

/**
 * Local QR delivery state only. The resolver backend, pending-page hosting
 * and mapping sync are issue #6 and need an owner network-permission
 * decision; BeatDrop has no INTERNET permission and this model adds none.
 * Locally, CANCELLED is the revoked state: no payload is shown for it, but
 * revoking locally cannot revoke a provider URL already copied.
 */
final class QrDelivery {
    enum ResolverState { PENDING, READY, REVOKED }

    private QrDelivery() {}

    static ResolverState state(DeliveryRequest.Item item) {
        requireQr(item);
        return switch (item.state()) {
            case PENDING_LINK -> ResolverState.PENDING;
            case READY, AWAITING_APPROVAL, REVIEW_REQUIRED, SENT -> ResolverState.READY;
            case FAILED, CANCELLED -> ResolverState.REVOKED;
        };
    }

    /** Only a ready Firebase recipient QR is shown; pending has no preview. */
    static String payload(DeliveryRequest.Item item) {
        return switch (state(item)) {
            case PENDING -> throw new IllegalStateException("Only the Firebase recipient QR is shown");
            case READY -> DeliveryLink.validate(item.link()).url();
            case REVOKED -> throw new IllegalStateException("QR delivery revoked");
        };
    }

    static DeliveryRequest.Item revoke(DeliveryRequest.Item item) {
        requireQr(item);
        if (item.state() != DeliveryRequest.State.PENDING_LINK
                && item.state() != DeliveryRequest.State.READY)
            throw new IllegalStateException("Only pending or ready QR delivery can be revoked");
        return item.with(item.link(), DeliveryRequest.State.CANCELLED);
    }

    private static void requireQr(DeliveryRequest.Item item) {
        if (item.channel() != DeliveryChannel.QR)
            throw new IllegalArgumentException("Not a QR delivery item");
    }
}
