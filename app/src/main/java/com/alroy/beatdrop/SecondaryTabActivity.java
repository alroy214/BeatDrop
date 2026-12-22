package com.alroy.beatdrop;

import android.os.Bundle;
import android.widget.FrameLayout;
import androidx.appcompat.app.AppCompatActivity;

/** Legacy explicit intents still open the same first-party content. */
abstract class SecondaryTabActivity extends AppCompatActivity {
    abstract int tabId();

    @Override public void onCreate(Bundle savedState) {
        new Appearance(this).apply(this);
        super.onCreate(savedState);
        FrameLayout content = new FrameLayout(this);
        content.setId(R.id.beatdrop_tab_content);
        LocalTabs.mount(this, content, tabId());
        TabHost.show(getSupportFragmentManager(), tabId());
    }
}
