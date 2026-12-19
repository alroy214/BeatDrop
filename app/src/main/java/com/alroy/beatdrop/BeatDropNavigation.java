package com.alroy.beatdrop;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.navigation.NavigationBarView;

final class BeatDropNavigation {
    static final int VIDEOS=101, EVENT=102, QUEUE=103, BACKLOG=104, SETTINGS=105;
    static final String DESTINATION="com.alroy.beatdrop.NAV_DESTINATION";
    private BeatDropNavigation() {}
    static BottomNavigationView bar(AppCompatActivity a,int active,java.util.function.IntPredicate select) {
        BottomNavigationView bar=new BottomNavigationView(a);
        bar.setId(R.id.beatdrop_bottom_navigation);
        // The Activity shell owns system-bar insets; the Material bar must not add them again.
        ViewCompat.setOnApplyWindowInsetsListener(bar,null);
        bar.setItemTextAppearanceInactive(R.style.TextAppearance_BeatDrop_BottomTab);
        bar.setItemTextAppearanceActive(R.style.TextAppearance_BeatDrop_BottomTab);
        bar.setItemTextAppearanceActiveBoldEnabled(false);
        bar.setBackgroundColor(MaterialColors.getColor(bar,com.google.android.material.R.attr.colorSurfaceContainer));
        bar.setLabelVisibilityMode(NavigationBarView.LABEL_VISIBILITY_LABELED);
        bar.setItemHorizontalTranslationEnabled(false);
        bar.setItemIconSize(MaterialUi.dp(a,24));
        bar.setItemActiveIndicatorEnabled(true);
        bar.setItemActiveIndicatorWidth(MaterialUi.dp(a,52));
        bar.setItemActiveIndicatorHeight(MaterialUi.dp(a,32));
        bar.getMenu().add(0,VIDEOS,0,R.string.nav_videos).setIcon(R.drawable.ic_nav_videos);
        bar.getMenu().add(0,EVENT,1,R.string.nav_event).setIcon(R.drawable.ic_nav_event);
        bar.getMenu().add(0,QUEUE,2,R.string.nav_queue).setIcon(R.drawable.ic_nav_queue);
        bar.getMenu().add(0,BACKLOG,3,R.string.nav_backlog).setIcon(R.drawable.ic_nav_backlog);
        bar.getMenu().add(0,SETTINGS,4,R.string.nav_settings).setIcon(R.drawable.ic_nav_settings);
        bar.setSelectedItemId(active);
        bar.setOnItemSelectedListener(item->select.test(item.getItemId()));
        return bar;
    }
    static void insets(LinearLayout root) {
        ViewCompat.setOnApplyWindowInsetsListener(root,(v,insets)->{
            // Windows can briefly disagree on visibility during handoff. Reserve the same
            // system-bar/cutout space without using IME insets to size the navigation shell.
            var bars=insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars()
                    |WindowInsetsCompat.Type.displayCutout());
            if(v.getPaddingLeft()!=bars.left||v.getPaddingTop()!=bars.top
                    ||v.getPaddingRight()!=bars.right||v.getPaddingBottom()!=bars.bottom)
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }
    @SuppressWarnings("deprecation")
    static void launchTab(AppCompatActivity activity,Intent target,boolean replace) {
        // This applies only to switching BeatDrop's own tabs, not external providers.
        activity.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
                ActivityOptions.makeCustomAnimation(activity,0,0).toBundle());
        if (replace) activity.finish();
        if (Build.VERSION.SDK_INT < 34) activity.overridePendingTransition(0,0);
    }

    static void useFixedTransitions(AppCompatActivity a) {
        // Measure every tab against the same window model; the shell applies the insets once.
        WindowCompat.setDecorFitsSystemWindows(a.getWindow(),false);
        if (Build.VERSION.SDK_INT >= 34) {
            a.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN,0,0);
            a.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE,0,0);
        }
    }

    static void mount(LinearLayout root, BottomNavigationView bar) {
        float scaled = root.getResources().getDisplayMetrics().scaledDensity;
        int height = Math.max(MaterialUi.dp(root.getContext(), 80),
                MaterialUi.dp(root.getContext(), 56) + (int)Math.ceil(24 * scaled));
        root.addView(bar,new LinearLayout.LayoutParams(-1,height));
    }

    static void showSecondary(AppCompatActivity a,View content,int active) {
        useFixedTransitions(a);
        LinearLayout shell=MaterialUi.column(a);
        insets(shell);
        shell.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        mount(shell,bar(a,active,id->{
            if(id==active)return true;
            if(a.isFinishing())return false;
            // Replace the current secondary screen without briefly resuming the library.
            Intent next;
            if(id==QUEUE)next=new Intent(a,QueueActivity.class);
            else if(id==BACKLOG)next=new Intent(a,BacklogActivity.class);
            else if(id==SETTINGS)next=new Intent(a,SettingsActivity.class);
            else if(id==VIDEOS||id==EVENT)next=new Intent(a,MainActivity.class).setAction(DESTINATION)
                    .putExtra(DESTINATION,id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            else return false;
            launchTab(a,next,true);
            return false;
        }));
        a.setContentView(shell);
    }
}
