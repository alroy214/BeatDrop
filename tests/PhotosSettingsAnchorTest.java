package com.alroy.beatdrop;

public final class PhotosSettingsAnchorTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        check(PhotosSettingsAnchor.matches("settings_button", null, "", ""));
        check(PhotosSettingsAnchor.matches("", "Photos settings", "", ""));
        check(PhotosSettingsAnchor.matches("", "הגדרות", "", ""));
        check(PhotosSettingsAnchor.matches("", "Paramètres", "Paramètres", ""));
        check(!PhotosSettingsAnchor.matches("", "Vacation settings.jpg", "", ""));
        check(!PhotosSettingsAnchor.matches("gallery_item", "Backup settings", "", ""));
        check(!PhotosSettingsAnchor.matches("", "", "", ""));
        check(!PhotosSettingsAnchor.matches("settings_help", null, "", ""));
        check(PhotosSettingsAnchor.owner("com.alroy.beatdrop.preview"));
        check(PhotosSettingsAnchor.owner("com.alroy.beatdrop"));
        check(!PhotosSettingsAnchor.owner("com.google.android.apps.photos"));
        System.out.println("PASS: 11 Photos settings anchor and module routing assertions");
    }
}
