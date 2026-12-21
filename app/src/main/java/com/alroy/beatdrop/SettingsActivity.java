package com.alroy.beatdrop;

/** Standalone entry for existing explicit intents; app tabs use the same view in MainActivity. */
public final class SettingsActivity extends SecondaryTabActivity {
    @Override int tabId() { return BeatDropNavigation.SETTINGS; }
}
