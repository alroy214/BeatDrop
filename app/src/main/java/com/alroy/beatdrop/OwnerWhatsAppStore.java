package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Owner's own WhatsApp number, stored only on this device in its own
 * private preferences. It is never written to the delivery queue or the
 * Muse handoff export.
 */
final class OwnerWhatsAppStore {
    private final SharedPreferences preferences;

    OwnerWhatsAppStore(Context context) {
        preferences = context.getSharedPreferences("owner_whatsapp", Context.MODE_PRIVATE);
    }

    /** Normalized saved number, or null when none has been saved yet. */
    synchronized String get() {
        String existing = preferences.getString("number", null);
        if (existing == null) return null;
        try {
            return OwnerWhatsApp.normalize(existing);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Saved owner number unreadable", e);
        }
    }

    /** Validates and saves; returns the normalized number. */
    synchronized String save(String raw) {
        String number = OwnerWhatsApp.normalize(raw);
        if (!preferences.edit().putString("number", number).commit())
            throw new IllegalStateException("Cannot persist owner number");
        return number;
    }
}
