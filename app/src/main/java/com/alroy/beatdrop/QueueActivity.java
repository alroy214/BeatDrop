package com.alroy.beatdrop;

/** Retains the existing standalone Activity entry for explicit intents. */
public final class QueueActivity extends SecondaryTabActivity {
    @Override int tabId() { return LocalTabs.QUEUE; }
}
