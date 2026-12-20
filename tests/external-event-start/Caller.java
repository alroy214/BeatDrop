package com.alroy.eventproof.externalcaller;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

public final class Caller extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Button button = new Button(this);
        button.setText("Request BeatDrop START");
        button.setOnClickListener(v -> {
            if (!hasWindowFocus()) return;
            sendBroadcast(new Intent("com.alroy.beatdrop.REQUEST_EVENT_START")
                    .setClassName("com.alroy.beatdrop.preview", "com.alroy.beatdrop.ExternalEventStartReceiver"));
        });
        setContentView(button);
    }
}
