package com.alroy.beatdrop;

/** Receives an already-approved Drive link; has no access to Drive or consent APIs. */
final class ManagedDriveHandoff {
    record Plan(DeliveryRequest.Item item, boolean publish) {}

    private ManagedDriveHandoff() {}

    static Plan forward(DeliveryRequest.Item item, ManagedQr.State remote,
            String receiptVideo, String existingDriveLink) {
        if (item.channel() != DeliveryChannel.QR || !item.video().equals(receiptVideo))
            throw new IllegalArgumentException("Receipt does not match QR video");
        if (DeliveryLink.validate(existingDriveLink).kind() != DeliveryLink.Kind.DRIVE)
            throw new IllegalArgumentException("Expected confirmed Drive link");
        String canonical = ManagedQr.providerLink(existingDriveLink);
        if (item.link() != null && !canonical.equals(ManagedQr.providerLink(item.link())))
            throw new IllegalStateException("QR already has a different link");
        if (remote == ManagedQr.State.READY && item.state() == DeliveryRequest.State.READY)
            return new Plan(item, false);
        if (remote != ManagedQr.State.PENDING && remote != ManagedQr.State.PUBLICATION_PENDING)
            throw new IllegalStateException("QR is not reserved for publication");
        if (item.state() == DeliveryRequest.State.PENDING_LINK)
            return new Plan(DeliveryRequest.associateLink(item, canonical), true);
        if (item.state() == DeliveryRequest.State.READY)
            return new Plan(item, true);
        throw new IllegalStateException("QR delivery is closed");
    }
}
