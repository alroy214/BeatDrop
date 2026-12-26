package com.alroy.beatdrop;

import android.content.Context;

/** Store build stub: Regular tier, Drive links, nothing to detect. */
final class TierDetector {
    private TierDetector() {}

    static boolean moduleLoaded() { return false; }

    static CapabilityTier.RootState rootState(Context context) {
        return CapabilityTier.RootState.NOT_CHECKED;
    }

    static CapabilityTier.Tier tier(Context context) {
        return CapabilityTier.Tier.NORMAL;
    }

    static CapabilityTier.LinkSource linkSource(Context context) {
        return CapabilityTier.LinkSource.DRIVE;
    }
}
