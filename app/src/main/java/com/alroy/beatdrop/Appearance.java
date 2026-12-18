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
        if (palette() != 6 || (wallpaperEnabled() && wallpaperAvailable())) return;
        if (view instanceof com.google.android.material.button.MaterialButton button) {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            android.content.res.ColorStateList original = button.getBackgroundTintList();
            int disabled = original == null ? 0xff777777 : original.getColorForState(states[0], 0xff777777);
            int disabledText = button.getTextColors().getColorForState(states[0], 0xff777777);
            button.setBackgroundTintList(new android.content.res.ColorStateList(states, new int[]{disabled, custom()}));
            button.setTextColor(new android.content.res.ColorStateList(states, new int[]{disabledText, AccentColor.text(custom())}));
        }
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) tint(group.getChildAt(i));
    }
}
