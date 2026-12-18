package com.alroy.beatdrop;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import com.alroy.foundation.preferences.PreferencePolicy;
import java.util.Arrays;
import java.util.List;

/** Thin Android adapter: AndroidX storage and Activity recreation, shared locale policy. */
final class AppLanguage {
    private static final List<String> TAGS = Arrays.asList("", "en", "he", "es");

    private AppLanguage() {}

    static int selectedIndex() {
        LocaleListCompat selected = AppCompatDelegate.getApplicationLocales();
        if (selected.isEmpty()) return 0;
        String tag = selected.get(0).toLanguageTag();
        if (!PreferencePolicy.isSupportedLocaleSelection(tag, TAGS)) return -1;
        return TAGS.indexOf(PreferencePolicy.normalizeLocaleTag(tag, TAGS));
    }

    static void choose(int index) {
        if (index < 0 || index >= TAGS.size() || index == selectedIndex()) return;
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(TAGS.get(index)));
    }
}
