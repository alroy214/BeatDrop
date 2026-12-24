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
    /**
     * The user's chosen colors as a full scheme, mirroring the Settings
     * appearance panel: background = chosen surface, cards/nav are layers
     * of it, hero is the accent container over it. Before this, only the
     * root was painted and cards/hero/nav kept theme colors, so the chosen
     * background color effectively vanished on Home (Preview 535).
     * Null when no explicit shared/custom color is chosen; theme pairs
     * (tests/theme_contrast_test.py) already guarantee >= 4.5:1 then.
     */
    static final class Scheme {
        final Integer accent; final Integer foreground;
        final int background, card, hero, nav, outline;
        Scheme(Integer accent, Integer foreground, int background, int card,
               int hero, int nav, int outline) {
            this.accent = accent; this.foreground = foreground;
            this.background = background; this.card = card; this.hero = hero;
            this.nav = nav; this.outline = outline;
        }
        int textOn(int bg) {
            return foreground != null && AccentColor.contrast(foreground, bg) >= 4.5
                    ? foreground : AccentColor.text(bg);
        }
    }
    Scheme scheme(android.view.View view) {
        Integer accent = null, surface = null, foreground = null;
        if (hasSharedAppearance()) {
            var colors = SharedAppearanceHost.resolve(this, view.getContext());
            accent = colors.getAccent(); surface = colors.getSurface();
            foreground = colors.getForeground();
        } else if (palette() == 6) {
            accent = custom();
        }
        if (accent == null && surface == null) return null;
        int background = surface != null ? surface
                : com.google.android.material.color.MaterialColors.getColor(view,
                        com.google.android.material.R.attr.colorSurface);
        int text = foreground != null && AccentColor.contrast(foreground, background) >= 4.5
                ? foreground : AccentColor.text(background);
        int card = surface != null ? AccentColor.blend(background, text, 0.035)
                : com.google.android.material.color.MaterialColors.getColor(view,
                        com.google.android.material.R.attr.colorSurfaceContainerLow);
        int hero = accent != null ? AccentColor.blend(background, accent, 0.30)
                : com.google.android.material.color.MaterialColors.getColor(view,
                        com.google.android.material.R.attr.colorPrimaryContainer);
        int nav = surface != null ? AccentColor.blend(background, text, 0.065)
                : com.google.android.material.color.MaterialColors.getColor(view,
                        com.google.android.material.R.attr.colorSurfaceContainer);
        int outline = AccentColor.blend(background, text, 0.30);
        return new Scheme(accent, foreground, background, card, hero, nav, outline);
    }
    /** Apply the chosen scheme to a whole tree, by actual background. */
    void tint(android.view.View view) {
        Scheme scheme = scheme(view);
        if (scheme == null) return;
        view.setBackgroundColor(scheme.background);
        tintTheme(view, scheme, scheme.background);
    }
    /** Retint a subtree created after the main tint pass, on a card. */
    void tintOnCard(android.view.View view) {
        Scheme scheme = scheme(view);
        if (scheme != null) tintTheme(view, scheme, scheme.card);
    }
    private void tintTheme(android.view.View view, Scheme scheme, int background) {
        int bg = background;
        if (view instanceof com.google.android.material.card.MaterialCardView card) {
            if (MaterialUi.HERO_TAG.equals(view.getTag())) bg = scheme.hero;
            else if (MaterialUi.CARD_TAG.equals(view.getTag())) bg = scheme.card;
            card.setCardBackgroundColor(bg);
            card.setStrokeColor(scheme.outline);
        } else if (view instanceof com.google.android.material.navigation.NavigationBarView bar) {
            bg = scheme.nav;
            bar.setBackgroundColor(bg);
            int active = scheme.accent != null
                    ? AccentColor.readableOn(scheme.accent, bg) : scheme.textOn(bg);
            int inactive = scheme.textOn(bg);
            int[][] states = {{android.R.attr.state_checked}, {}};
            var colors = new android.content.res.ColorStateList(
                    states, new int[]{active, inactive});
            bar.setItemTextColor(colors);
            bar.setItemIconTintList(colors);
            if (scheme.accent != null)
                bar.setItemActiveIndicatorColor(android.content.res.ColorStateList.valueOf(
                        AccentColor.blend(bg, scheme.accent, 0.30)));
        }
        if (scheme.accent != null
                && view instanceof com.google.android.material.button.MaterialButton button) {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            android.content.res.ColorStateList original = button.getBackgroundTintList();
            int disabled = original == null ? 0xff777777
                    : original.getColorForState(states[0], 0xff777777);
            int disabledText = button.getTextColors().getColorForState(states[0], 0xff777777);
            if (android.graphics.Color.alpha(disabled) == 0
                    && (original == null
                        || android.graphics.Color.alpha(original.getDefaultColor()) == 0)) {
                // Outlined/text button: unfilled, colored against the
                // background it actually sits on (hero vs card vs page).
                // One color for both dark page and light hero cannot reach
                // 4.5:1 on both and fell back to invisible white.
                int readable = AccentColor.readableOn(scheme.accent, bg);
                button.setTextColor(new android.content.res.ColorStateList(
                        states, new int[]{disabledText, readable}));
                button.setStrokeColor(android.content.res.ColorStateList.valueOf(readable));
            } else {
                button.setBackgroundTintList(new android.content.res.ColorStateList(
                        states, new int[]{disabled, scheme.accent}));
                button.setTextColor(new android.content.res.ColorStateList(
                        states, new int[]{disabledText, AccentColor.text(scheme.accent)}));
            }
        } else if (view instanceof android.widget.Button button) {
            // Borderless buttons (dismiss, show all): readable accent text.
            if (scheme.accent != null)
                button.setTextColor(AccentColor.readableOn(scheme.accent, bg));
        } else if (view instanceof com.google.android.material.checkbox.MaterialCheckBox box) {
            box.setTextColor(scheme.textOn(bg));
            if (scheme.accent != null) {
                int readable = AccentColor.readableOn(scheme.accent, bg);
                box.setButtonTintList(new android.content.res.ColorStateList(
                        new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{readable, scheme.textOn(bg)}));
            }
        } else if (view instanceof android.widget.EditText edit) {
            edit.setTextColor(scheme.textOn(bg));
            edit.setHintTextColor(AccentColor.blend(scheme.textOn(bg), bg, 0.25));
        } else if (view instanceof android.widget.TextView label) {
            if (MaterialUi.CHIP_TAG.equals(view.getTag())
                    && view.getBackground() instanceof android.graphics.drawable.GradientDrawable pill) {
                int pillBg = scheme.accent != null
                        ? AccentColor.blend(bg, scheme.accent, 0.25)
                        : AccentColor.blend(bg, scheme.textOn(bg), 0.13);
                pill.mutate(); pill.setColor(pillBg);
                label.setTextColor(scheme.textOn(pillBg));
            } else {
                label.setTextColor(scheme.textOn(bg));
            }
        }
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++)
                tintTheme(group.getChildAt(i), scheme, bg);
    }
}
