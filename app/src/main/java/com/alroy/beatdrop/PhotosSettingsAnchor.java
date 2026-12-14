package com.alroy.beatdrop;

import java.util.Locale;
import java.util.Set;

/** Exact settings affordances, never arbitrary gallery text or a firmware/version gate. */
public final class PhotosSettingsAnchor {
    private static final Set<String> IDS = Set.of("settings", "settings_button",
            "settings_icon", "settings_menu_item", "menu_settings", "action_settings",
            "photos_settings", "photos_settings_button", "photos_settings_menu_item",
            "account_menu_settings", "settings_row");
    private static final Set<String> LABELS = Set.of("settings", "photos settings",
            "google photos settings", "הגדרות", "הגדרות תמונות", "הגדרות google photos");
    private PhotosSettingsAnchor() {}
    private static String normalized(CharSequence value) {
        return value == null ? "" : value.toString().strip().toLowerCase(Locale.ROOT);
    }
    public static boolean matches(String resourceEntry, CharSequence label, CharSequence localizedSettings,
                                  CharSequence localizedPhotosSettings) {
        String text = normalized(label);
        return IDS.contains(normalized(resourceEntry)) || (!text.isEmpty()
                && (LABELS.contains(text) || text.equals(normalized(localizedSettings))
                || text.equals(normalized(localizedPhotosSettings))));
    }
    public static boolean owner(String name) {
        return "com.alroy.beatdrop".equals(name) || "com.alroy.beatdrop.preview".equals(name);
    }
}
