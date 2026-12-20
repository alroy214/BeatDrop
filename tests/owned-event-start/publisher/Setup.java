package com.alroy.eventproof.publisher;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Bundle;
import android.widget.Button;

public final class Setup extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("event", "Synthetic event", NotificationManager.IMPORTANCE_LOW));
        Button button = new Button(this);
        button.setText("Authorize one synthetic start");
        button.setOnClickListener(v -> {
            if (!Broker.ready(this)) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
                return; // A separate deliberate tap arms it after permission.
            }
            Broker.arm();
        });
        setContentView(button);
    }
}
