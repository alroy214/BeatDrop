package com.alroy.beatdrop;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;

final class TabHost {
    private static final int[] IDS = {BeatDropNavigation.QUEUE, BeatDropNavigation.BACKLOG, BeatDropNavigation.SETTINGS};
    private TabHost() {}

    static boolean isSecondary(int id) {
        for (int tab : IDS) if (id == tab) return true;
        return false;
    }

    static void show(FragmentManager manager, int selected) {
        var change = manager.beginTransaction().setReorderingAllowed(true);
        for (int id : IDS) {
            String tag = "beatdrop-tab-" + id;
            Fragment fragment = manager.findFragmentByTag(tag);
            if (fragment == null && id == selected) {
                fragment = switch (id) {
                    case BeatDropNavigation.QUEUE -> new QueueTab();
                    case BeatDropNavigation.BACKLOG -> new BacklogTab();
                    case BeatDropNavigation.SETTINGS -> new SettingsTab();
                    default -> throw new IllegalArgumentException("Unknown tab");
                };
                change.add(R.id.beatdrop_tab_content, fragment, tag);
            }
            if (fragment != null) {
                if (id == selected) change.show(fragment).setMaxLifecycle(fragment, Lifecycle.State.RESUMED);
                else change.hide(fragment).setMaxLifecycle(fragment, Lifecycle.State.STARTED);
            }
        }
        change.commitNow();
    }

    static void done(Fragment tab) {
        var activity = tab.requireActivity();
        if (activity instanceof MainActivity main) main.returnToPrimaryTab();
        else {
            activity.setResult(android.app.Activity.RESULT_OK);
            activity.finish();
        }
    }
}
