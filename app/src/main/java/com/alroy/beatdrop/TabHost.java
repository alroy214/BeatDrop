package com.alroy.beatdrop;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;

/** Secondary screens have one lifecycle owner and no separate tab shell in MainActivity. */
final class TabHost {
    private static final int[] IDS = {LocalTabs.QUEUE, LocalTabs.BACKLOG, LocalTabs.SETTINGS};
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
                    case LocalTabs.QUEUE -> new QueueTab();
                    case LocalTabs.BACKLOG -> new BacklogTab();
                    case LocalTabs.SETTINGS -> new SettingsTab();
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

    static void done(Fragment tab, boolean reportResult) {
        var activity = tab.requireActivity();
        if (activity instanceof MainActivity main) main.returnToVideos();
        else {
            if (reportResult) activity.setResult(android.app.Activity.RESULT_OK);
            activity.finish();
        }
    }
}
