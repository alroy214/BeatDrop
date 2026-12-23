package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import com.google.android.material.color.DynamicColors;
import com.alroy.foundation.preferences.PreferencePolicy;
import com.alroy.foundation.preferences.PreferencePolicy.ColorMode;

final class Appearance {
    private static final int LEGACY_WALLPAPER_PALETTE = 5;
    private final SharedPreferences preferences;
    Appearance(Context context) {
        preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
    }
    private int storedPalette() { return Math.max(0, Math.min(6, preferences.getInt("palette", 0))); }
    int palette() { return storedPalette() == LEGACY_WALLPAPER_PALETTE ? 0 : storedPalette(); }
    int paletteChoice() { return palette() == 6 ? 5 : palette(); }
    boolean wallpaperEnabled() {
        return preferences.getBoolean("wallpaper_colors", storedPalette() == LEGACY_WALLPAPER_PALETTE);
    }
    boolean wallpaperAvailable() {
        return PreferencePolicy.useDynamicColors(ColorMode.DYNAMIC, Build.VERSION.SDK_INT)
                && DynamicColors.isDynamicColorAvailable();
    }
    void saveWallpaperEnabled(boolean enabled) {
        preferences.edit().putBoolean("wallpaper_colors", enabled).apply();
    }
    int night() { return Math.max(0, Math.min(2, preferences.getInt("night", 0))); }
    void savePalette(int value) {
        preferences.edit().putBoolean("wallpaper_colors", wallpaperEnabled()).putInt("palette", value).apply();
    }
    int custom() { return preferences.getInt("custom", 0xff6750a4); }
    void saveCustom(int value) { preferences.edit().putBoolean("wallpaper_colors", wallpaperEnabled())
                .putInt("custom", value | 0xff000000).putInt("palette", 6).apply(); }
    void saveNight(int value) { preferences.edit().putInt("night", value).apply(); }
    boolean hasSharedAppearance() { return preferences.getBoolean("shared_appearance", false); }
    Integer readColor(String role) {
        String key = "shared_" + role;
        return preferences.contains(key) ? preferences.getInt(key, 0) : null;
    }
    void saveShared(int night, boolean dynamic, Integer accent, Integer surface, Integer foreground) {
        SharedPreferences.Editor edit = preferences.edit().putBoolean("shared_appearance", true)
                .putInt("palette", 0).putInt("night", night).putBoolean("wallpaper_colors", dynamic);
        writeColor(edit, "accent", accent);
        writeColor(edit, "surface", surface);
        writeColor(edit, "foreground", foreground);
        edit.apply();
    }
    private static void writeColor(SharedPreferences.Editor edit, String role, Integer value) {
        if (value == null) edit.remove("shared_" + role);
        else edit.putInt("shared_" + role, value);
    }
    String key() {
        return palette() + ":" + night() + ":" + custom() + ":" + wallpaperEnabled()
                + ":" + readColor("accent") + ":" + readColor("surface") + ":" + readColor("foreground");
    }
    String[] swatches() { return preferences.getString("shared_swatches", "").split(","); }
    void saveSwatches(String colors) { preferences.edit().putString("shared_swatches", colors).apply(); }
    void apply(AppCompatActivity activity) {
        int[] themes = {R.style.Theme_BeatDrop, R.style.Theme_BeatDrop_Blue,
                R.style.Theme_BeatDrop_Green, R.style.Theme_BeatDrop_Rose,
                R.style.Theme_BeatDrop_Orange, R.style.Theme_BeatDrop, R.style.Theme_BeatDrop};
        int[] modes = {AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES};
        activity.getDelegate().setLocalNightMode(modes[night()]);
        activity.setTheme(themes[palette()]);
        if (wallpaperEnabled() && wallpaperAvailable()) DynamicColors.applyToActivityIfAvailable(activity);
    }
    /** Custom color applies to visible primary Material buttons, including newly created rows. */
    void tint(android.view.View view) {
        if (wallpaperEnabled() && wallpaperAvailable()) return;
        int surface = com.google.android.material.color.MaterialColors.getColor(view,
                com.google.android.material.R.attr.colorSurface);
        int hero = com.google.android.material.color.MaterialColors.getColor(view,
                com.google.android.material.R.attr.colorPrimaryContainer);
        if (hasSharedAppearance()) {
            var colors = SharedAppearanceHost.resolve(this, view.getContext());
            if (colors.getSurface() != null) surface = colors.getSurface();
            tintTheme(view, colors.getAccent(), colors.getForeground(), surface, hero);
            if (colors.getSurface() != null) view.setBackgroundColor(colors.getSurface());
            return;
        }
        if (palette() != 6) return;
        tintTheme(view, custom(), null, surface, hero);
    }
    private void tintTheme(android.view.View view, Integer accent, Integer textColor,
                           int surface, int hero) {
        if (accent != null && view instanceof com.google.android.material.button.MaterialButton button) {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            android.content.res.ColorStateList original = button.getBackgroundTintList();
            int disabled = original == null ? 0xff777777 : original.getColorForState(states[0], 0xff777777);
            int disabledText = button.getTextColors().getColorForState(states[0], 0xff777777);
            if (android.graphics.Color.alpha(disabled) == 0
                    && (original == null
                        || android.graphics.Color.alpha(original.getDefaultColor()) == 0)) {
                // Outlined/text button: keep it unfilled (hero Event/Camera
                // must stay distinct from the filled action) and shade the
                // accent until its text/stroke read on surface and hero.
                int readable = AccentColor.readableOn(accent, surface, hero);
                button.setTextColor(new android.content.res.ColorStateList(
                        states, new int[]{disabledText, readable}));
                button.setStrokeColor(android.content.res.ColorStateList.valueOf(readable));
            } else {
                button.setBackgroundTintList(new android.content.res.ColorStateList(
                        states, new int[]{disabled, accent}));
                button.setTextColor(new android.content.res.ColorStateList(
                        states, new int[]{disabledText, AccentColor.text(accent)}));
            }
        }
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++)
                tintTheme(group.getChildAt(i), accent, textColor, surface, hero);
        // A shared foreground is chosen for the surface; hero text sits on
        // primaryContainer. Only apply it where it stays readable on both,
        // otherwise keep the theme's paired on-color.
        if (textColor != null && AccentColor.contrast(textColor, surface) >= 4.5
                && AccentColor.contrast(textColor, hero) >= 4.5
                && view instanceof android.widget.TextView label
                && !(view instanceof android.widget.Button) && !(view instanceof android.widget.EditText)) {
            label.setTextColor(textColor);
        }
    }
}
