package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import com.google.android.material.color.DynamicColors;

final class Appearance {
    private final SharedPreferences preferences;
    Appearance(Context context) {
        preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
    }
    int palette() { return Math.max(0, Math.min(5, preferences.getInt("palette", 0))); }
    int night() { return Math.max(0, Math.min(2, preferences.getInt("night", 0))); }
    void savePalette(int value) { preferences.edit().putInt("palette", value).apply(); }
    void saveNight(int value) { preferences.edit().putInt("night", value).apply(); }
    void apply(AppCompatActivity activity) {
        int[] themes = {R.style.Theme_BeatDrop, R.style.Theme_BeatDrop_Blue,
                R.style.Theme_BeatDrop_Green, R.style.Theme_BeatDrop_Rose,
                R.style.Theme_BeatDrop_Orange, R.style.Theme_BeatDrop};
        int[] modes = {AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES};
        activity.getDelegate().setLocalNightMode(modes[night()]);
        activity.setTheme(themes[palette()]);
        if (palette() == 5) DynamicColors.applyToActivityIfAvailable(activity);
    }
}
