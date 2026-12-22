package com.alroy.beatdrop;

import android.app.ActivityOptions;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.navigation.NavigationBarView;

/** One bottom bar for BeatDrop-owned screens. Event is an action, not a tab. */
final class LocalTabs {
    static final int VIDEOS = 101, EVENT = 102, QUEUE = 103, BACKLOG = 104, SETTINGS = 105;
    private LocalTabs() {}

    static void mount(AppCompatActivity activity, View content, int active) {
        LocalEventControl event = new LocalEventControl(activity,
                error -> android.widget.Toast.makeText(activity, error, android.widget.Toast.LENGTH_LONG).show(),
                baseline -> {});
        mount(activity, content, active, event::toggle);
    }

    static void mount(AppCompatActivity activity, View content, int active, Runnable eventAction) {
        LinearLayout shell = new LinearLayout(activity);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        BottomNavigationView bar = new BottomNavigationView(activity);
        bar.setLabelVisibilityMode(NavigationBarView.LABEL_VISIBILITY_LABELED);
        bar.setItemHorizontalTranslationEnabled(false);
        bar.getMenu().add(0, VIDEOS, 0, R.string.nav_videos).setIcon(R.drawable.ic_nav_videos);
        bar.getMenu().add(0, EVENT, 1, R.string.nav_event).setIcon(R.drawable.ic_beatdrop_event_waveform);
        bar.getMenu().add(0, QUEUE, 2, R.string.nav_queue).setIcon(R.drawable.ic_nav_queue);
        bar.getMenu().add(0, BACKLOG, 3, R.string.nav_backlog).setIcon(R.drawable.ic_nav_backlog);
        bar.getMenu().add(0, SETTINGS, 4, R.string.nav_settings).setIcon(R.drawable.ic_nav_settings);
        bar.setSelectedItemId(active);
        bar.setOnItemSelectedListener(item -> {
            if (item.getItemId() == EVENT) {
                eventAction.run();
                return false;
            }
            return navigate(activity, active, item.getItemId());
        });
        shell.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        activity.setContentView(shell);
    }

    @SuppressWarnings("deprecation")
    private static boolean navigate(AppCompatActivity activity, int active, int target) {
        if (active == target) return true;
        if (activity.isFinishing()) return false;
        if (target == VIDEOS) {
            Intent library = new Intent(activity, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            activity.startActivity(library, ActivityOptions.makeCustomAnimation(activity, 0, 0).toBundle());
            activity.finish();
        } else {
            Class<?> destination = switch (target) {
                case QUEUE -> QueueActivity.class;
                case BACKLOG -> BacklogActivity.class;
                case SETTINGS -> SettingsActivity.class;
                default -> null;
            };
            if (destination == null) return false;
            Intent next = new Intent(activity, destination).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
            activity.startActivity(next, ActivityOptions.makeCustomAnimation(activity, 0, 0).toBundle());
            if (active != VIDEOS) activity.finish();
        }
        activity.overridePendingTransition(0, 0);
        return false; // Leave the old selection stable until the target screen takes focus.
    }
}
