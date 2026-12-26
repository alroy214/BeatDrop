package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * One-time setup choices. Regular is the clean default; Xposed is an
 * opt-in extra and root is never required or gating. Once setup is done
 * the Event screen shows actions/state only and never nags again.
 * Muse connection is also one-time, from Settings.
 */
final class SetupState {
    private final SharedPreferences preferences;
    SetupState(Context context) {
        preferences = context.getSharedPreferences("setup", Context.MODE_PRIVATE);
    }
    boolean done() { return preferences.getBoolean("done", false); }
    boolean hasChosenMode() { return preferences.contains("xposed"); }
    boolean xposedChosen() {
        return !BuildConfig.STORE && preferences.getBoolean("xposed", false);
    }
    /** No explicit choice yet: default to the detected active mode, so a
     *  phone already running the module opens on Xposed, not Regular. */
    boolean xposedChosen(boolean detectedActive) {
        return !BuildConfig.STORE && preferences.getBoolean("xposed", detectedActive);
    }
    void choose(boolean xposed) {
        if (BuildConfig.STORE) return;
        preferences.edit().putBoolean("xposed", xposed).apply();
    }
    boolean checked(String key) { return preferences.getBoolean("check_" + key, false); }
    void setChecked(String key, boolean value) {
        preferences.edit().putBoolean("check_" + key, value).apply();
    }
    void finish() { preferences.edit().putBoolean("done", true).apply(); }
    void reset() { preferences.edit().putBoolean("done", false).apply(); }
    boolean notificationNoticeDismissed() {
        return preferences.getBoolean("notification_notice_dismissed", false);
    }
    void dismissNotificationNotice() {
        preferences.edit().putBoolean("notification_notice_dismissed", true).apply();
    }
    boolean museConnected() { return preferences.getBoolean("muse_connected", false); }
    void setMuseConnected(boolean connected) {
        preferences.edit().putBoolean("muse_connected", connected).apply();
    }
    /** Stable pairing code shared once with Muse; not a secret credential. */
    String musePairingCode() {
        String code = preferences.getString("muse_pairing", null);
        if (code == null) {
            code = "BD-" + Integer.toHexString(
                    (int) (System.currentTimeMillis() & 0xfffff)).toUpperCase(java.util.Locale.ROOT);
            preferences.edit().putString("muse_pairing", code).apply();
        }
        return code;
    }
}
