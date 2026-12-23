package com.alroy.beatdrop;

/** Legacy entry: Backlog now lives inside the Queue tab as its second mode. */
public final class BacklogActivity extends SecondaryTabActivity {
    @Override int tabId() { return BeatDropNavigation.QUEUE; }
    @Override boolean backlogMode() { return true; }
}
