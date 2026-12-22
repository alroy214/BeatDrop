package com.alroy.beatdrop;

/** Retains the existing standalone Activity entry for explicit intents. */
public final class SettingsActivity extends SecondaryTabActivity {
    @Override int tabId() { return LocalTabs.SETTINGS; }
}
