package com.alroy.beatdrop;

/** Standalone entry for existing explicit intents; app tabs use the same view in MainActivity. */
public final class QueueActivity extends SecondaryTabActivity {
    @Override int tabId() { return BeatDropNavigation.QUEUE; }
}
