package com.alroy.beatdrop;

import com.google.android.material.materialswitch.MaterialSwitch;

/** Presentation-only standard for BeatDrop binary switches. */
final class BinarySwitchStyle {
    private BinarySwitchStyle() {}

    static void apply(MaterialSwitch toggle, boolean checked) {
        int target = MaterialUi.dp(toggle.getContext(), 48);
        toggle.setMinimumHeight(target);
        toggle.setMinimumWidth(target);
        // Preserve Material3 theme track/thumb and disabled state colors.
        // Only checked switches show a check; clearing avoids resource ID 0.
        if (checked) toggle.setThumbIconResource(R.drawable.ic_check);
        else toggle.setThumbIconDrawable(null);
    }
}
