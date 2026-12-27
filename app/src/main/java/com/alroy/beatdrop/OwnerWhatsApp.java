package com.alroy.beatdrop;

/**
 * Owner's own WhatsApp number for the self-forward fallback: BeatDrop opens
 * a draft to the owner containing only the link, and the owner forwards it
 * inside WhatsApp. The number is local-only owner data, never a recipient
 * identifier and never part of the Muse handoff export. Validation is
 * syntax only, reusing the WhatsApp channel rules.
 */
final class OwnerWhatsApp {
    private OwnerWhatsApp() {}

    /** Normalized international number, e.g. +12025550100. */
    static String normalize(String raw) {
        return DeliveryChannel.WHATSAPP_DRAFT.normalizeIdentifier(raw);
    }

    /** Display form that never shows the full number in dialogs or lists. */
    static String display(String number) {
        return DeliveryChannel.WHATSAPP_DRAFT.display(number);
    }

    /** True when an identifier is the owner's own number, in any accepted form. */
    static boolean isSelf(String ownerNumber, String identifier) {
        try {
            return normalize(ownerNumber).equals(normalize(identifier));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Draft text is the validated link only, so forwarding stays clean. */
    static String message(String link) {
        return DeliveryLink.validate(link).url();
    }

    /** Any ready item with a link can be self-forwarded, whatever its channel. */
    static boolean eligible(DeliveryRequest.Item item) {
        return item.state() == DeliveryRequest.State.READY && item.link() != null;
    }
}
