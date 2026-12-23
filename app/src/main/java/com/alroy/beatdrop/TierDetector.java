package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.io.File;

/**
 * Detects the capability tier without ever prompting. Passive root signs
 * (su binary, Magisk/KernelSU app) are checked by looking, never by
 * running su; a verified grant is recorded only after the owner taps
 * "Check root" in Settings and RootActions actually runs as uid 0.
 */
final class TierDetector {
    private static final String PREFS = "capability_tier";
    private static final String ROOT_STATE = "root_state";

    private TierDetector() {}

    static boolean moduleLoaded() { return XposedStatus.isModuleLoaded(); }

    static CapabilityTier.RootState rootState(Context context) {
        CapabilityTier.RootState stored = CapabilityTier.parseRootState(
                prefs(context).getString(ROOT_STATE, null));
        if (stored == CapabilityTier.RootState.GRANTED
                || stored == CapabilityTier.RootState.DENIED
                || stored == CapabilityTier.RootState.NOT_FOUND) return stored;
        return passiveRootSigns(context)
                ? CapabilityTier.RootState.PRESENT : CapabilityTier.RootState.NOT_CHECKED;
    }

    static void recordRootState(Context context, CapabilityTier.RootState state) {
        prefs(context).edit().putString(ROOT_STATE, state.name()).apply();
    }

    static CapabilityTier.Tier tier(Context context) {
        return CapabilityTier.resolve(moduleLoaded(), rootState(context));
    }

    static CapabilityTier.LinkSource linkSource(Context context) {
        return CapabilityTier.linkSource(tier(context));
    }

    /** Looking only: file/package presence, no su invocation, no prompt. */
    static boolean passiveRootSigns(Context context) {
        for (String path : CapabilityTier.SU_PATHS)
            if (new File(path).exists()) return true;
        PackageManager pm = context.getPackageManager();
        for (String pkg : CapabilityTier.ROOT_MANAGER_PACKAGES) {
            try {
                pm.getPackageInfo(pkg, 0);
                return true;
            } catch (PackageManager.NameNotFoundException | SecurityException absent) {
                // Not installed or not visible; keep looking.
            }
        }
        return false;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
