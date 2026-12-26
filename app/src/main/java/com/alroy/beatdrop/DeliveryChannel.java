package com.alroy.beatdrop;

import java.util.Locale;

/**
 * Recipient-chosen delivery channel. Identifier checks are syntax only:
 * no existence check, contact discovery or send instruction.
 */
enum DeliveryChannel {
    QR,
    INSTAGRAM,
    WHATSAPP_DRAFT,
    EMAIL;

    /** Returns the normalized identifier, or "" for QR which collects none. */
    String normalizeIdentifier(String raw) {
        return switch (this) {
            case QR -> qr(raw);
            case INSTAGRAM -> instagram(raw);
            case WHATSAPP_DRAFT -> "+" + WhatsAppRecipient.digits(raw);
            case EMAIL -> email(raw);
        };
    }

    /** Full identifier, never masked (Eitan: no email masking anywhere). */
    String display(String identifier) {
        String value = normalizeIdentifier(identifier);
        return switch (this) {
            case QR -> "QR";
            case INSTAGRAM -> "@" + value;
            case WHATSAPP_DRAFT, EMAIL -> value;
        };
    }

    private static String qr(String raw) {
        if (raw != null && !raw.isBlank())
            throw new IllegalArgumentException("QR delivery collects no identifier");
        return "";
    }

    private static String instagram(String raw) {
        if (raw == null) throw new IllegalArgumentException("Missing Instagram handle");
        String value = raw.trim();
        if (value.startsWith("@")) value = value.substring(1);
        value = value.toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9._]{1,30}") || value.startsWith(".") || value.endsWith(".")
                || value.contains(".."))
            throw new IllegalArgumentException("Invalid Instagram handle");
        return value;
    }

    private static String email(String raw) {
        if (raw == null) throw new IllegalArgumentException("Missing email address");
        String value = raw.trim().toLowerCase(Locale.ROOT);
        int at = value.indexOf('@');
        if (value.length() > 254 || at < 1 || at > 64 || at != value.lastIndexOf('@')
                || !value.matches("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9-]+(\\.[a-z0-9-]+)+")
                || value.contains("..") || value.startsWith(".") || value.endsWith(".")
                || value.contains("@.") || value.contains(".@") || value.contains("-.")
                || value.contains(".-"))
            throw new IllegalArgumentException("Invalid email address");
        return value;
    }
}
