package com.alroy.beatdrop;

/** Standalone entry for existing explicit intents; app tabs use the same view in MainActivity. */
public final class BacklogActivity extends SecondaryTabActivity {
    @Override int tabId() { return BeatDropNavigation.BACKLOG; }
}
