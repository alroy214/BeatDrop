package com.alroy.beatdrop;

import com.google.android.material.materialswitch.MaterialSwitch;

/** Presentation-only standard for BeatDrop binary switches. */
final class BinarySwitchStyle {
    private BinarySwitchStyle() {}

    static void apply(MaterialSwitch toggle) {
        int target = MaterialUi.dp(toggle.getContext(), 48);
        toggle.setMinimumHeight(target);
        toggle.setMinimumWidth(target);
        // Pointify uses the standard Material3 thumb without custom glyphs.
        // Track, thumb, disabled and selected colors remain theme-driven.
        toggle.setThumbIconDrawable(null);
    }
}
