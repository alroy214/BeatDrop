package com.alroy.beatdrop;

import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.activity.OnBackPressedCallback;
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
        shell.addView(bar(activity, active, eventAction, item -> navigate(activity, active, item)),
                new LinearLayout.LayoutParams(-1, -2));
        activity.setContentView(shell);
    }

    private static BottomNavigationView bar(AppCompatActivity activity, int active,
            Runnable eventAction, java.util.function.IntPredicate tabAction) {
        BottomNavigationView bar = new BottomNavigationView(activity);
        bar.setId(R.id.beatdrop_bottom_navigation);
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
            return tabAction.test(item.getItemId());
        });
        return bar;
    }

    /** The bar and the Videos view are mounted once. Only the selected secondary tab resumes. */
    static final class MountedHost {
        private static final String TAB_KEY = "beatdrop.mountedTab";
        private final AppCompatActivity activity;
        private final View videos;
        private final FrameLayout secondary;
        private final BottomNavigationView bar;
        private final Runnable leaveVideos;
        private final Runnable returnToVideos;
        private final OnBackPressedCallback back;
        private int active;

        MountedHost(AppCompatActivity activity, View videos, Bundle state, Runnable eventAction,
                Runnable leaveVideos, Runnable returnToVideos) {
            this.activity = activity;
            this.videos = videos;
            this.leaveVideos = leaveVideos;
            this.returnToVideos = returnToVideos;
            int restored = state == null ? VIDEOS : state.getInt(TAB_KEY, VIDEOS);
            active = TabHost.isSecondary(restored) ? restored : VIDEOS;
            LinearLayout shell = new LinearLayout(activity);
            shell.setOrientation(LinearLayout.VERTICAL);
            FrameLayout destination = new FrameLayout(activity);
            destination.addView(videos, new FrameLayout.LayoutParams(-1, -1));
            secondary = new FrameLayout(activity);
            secondary.setId(R.id.beatdrop_tab_content);
            destination.addView(secondary, new FrameLayout.LayoutParams(-1, -1));
            shell.addView(destination, new LinearLayout.LayoutParams(-1, 0, 1));
            bar = bar(activity, active, eventAction, this::show);
            shell.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            activity.setContentView(shell);
            back = new OnBackPressedCallback(active != VIDEOS) {
                @Override public void handleOnBackPressed() { select(VIDEOS); }
            };
            activity.getOnBackPressedDispatcher().addCallback(activity, back);
            render();
        }

        int selected() { return active; }
        void save(Bundle state) { state.putInt(TAB_KEY, active); }
        void select(int target) { if (target != active) bar.setSelectedItemId(target); }

        private boolean show(int target) {
            if (target == active) return true;
            if (activity.isFinishing() || activity.isDestroyed()
                    || activity.getSupportFragmentManager().isStateSaved()) return false;
            if (target != VIDEOS && !TabHost.isSecondary(target)) return false;
            if (active == VIDEOS) leaveVideos.run();
            active = target;
            render();
            back.setEnabled(active != VIDEOS);
            if (active == VIDEOS) returnToVideos.run();
            return true;
        }

        private void render() {
            videos.setVisibility(active == VIDEOS ? View.VISIBLE : View.GONE);
            secondary.setVisibility(active == VIDEOS ? View.GONE : View.VISIBLE);
            TabHost.show(activity.getSupportFragmentManager(), active);
        }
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
