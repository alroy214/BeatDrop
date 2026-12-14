package com.alroy.beatdrop;

/** Explicit international number only; never guesses a country code. */
final class WhatsAppRecipient {
    private WhatsAppRecipient() {}
    static String digits(String raw) {
        if (raw == null) throw new IllegalArgumentException("Missing number");
        String value = raw.trim();
        if (!value.matches("(?:\\+|00)[1-9][0-9 ()-]{6,25}"))
            throw new IllegalArgumentException("Use international format");
        value = value.replaceAll("[ ()-]", "");
        value = value.startsWith("+") ? value.substring(1) : value.substring(2);
        if (!value.matches("[1-9][0-9]{7,14}")) throw new IllegalArgumentException("Invalid number");
        return value;
    }
}
