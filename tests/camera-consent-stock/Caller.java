package com.alroy.eventproof.externalcaller;

import android.app.Activity;
import android.app.BroadcastOptions;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;

public final class Caller extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 120, 24, 24);
        Button identity = new Button(this);
        identity.setText("Request with sender identity");
        identity.setOnClickListener(v -> sendStart(true));
        root.addView(identity);
        Button noIdentity = new Button(this);
        noIdentity.setText("Request without sender identity");
        noIdentity.setOnClickListener(v -> sendStart(false));
        root.addView(noIdentity);
        setContentView(root);
    }

    private void sendStart(boolean shareIdentity) {
        if (!hasWindowFocus()) return;
        Intent start = new Intent("com.alroy.beatdrop.REQUEST_EVENT_START").setClassName(
                "com.alroy.beatdrop.preview", "com.alroy.beatdrop.ExternalEventStartReceiver");
        if (shareIdentity) {
            sendBroadcast(start, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        } else {
            sendBroadcast(start);
        }
    }
}
