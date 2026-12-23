package com.alroy.beatdrop;

import android.content.Intent;
import android.os.Bundle;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;

abstract class SecondaryTabActivity extends AppCompatActivity {
    abstract int tabId();
    boolean backlogMode() { return false; }

    @Override protected void onCreate(Bundle state) {
        new Appearance(this).apply(this);
        super.onCreate(state);
        BeatDropNavigation.useFixedTransitions(this);
        LinearLayout root=MaterialUi.column(this);
        BeatDropNavigation.insets(root);
        FrameLayout content=new FrameLayout(this);
        content.setId(R.id.beatdrop_tab_content);
        root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        BeatDropNavigation.mount(root, BeatDropNavigation.bar(this,tabId(),id -> {
            if (id==tabId()) return true;
            Intent target=new Intent(this,MainActivity.class).setAction(BeatDropNavigation.DESTINATION)
                    .putExtra(BeatDropNavigation.DESTINATION,id)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            BeatDropNavigation.launchTab(this,target,true);
            return false;
        }));
        setContentView(root);
        TabHost.show(getSupportFragmentManager(),tabId(),
                tabId()==BeatDropNavigation.QUEUE ? backlogMode() : null);
        new Appearance(this).tint(root);
    }
}
