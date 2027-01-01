package com.alroy.beatdrop;

import android.app.Activity;
import android.os.Bundle;
import android.widget.FrameLayout;

/** Opaque lifecycle cover for the isolated managed-QR instrumented proof only. */
public final class ReconnectProofCoverActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!BuildConfig.DEBUG || !"com.alroy.beatdrop.managedqr".equals(getPackageName())) {
            throw new IllegalStateException("Disposable managed-QR proof only");
        }
        FrameLayout cover = new FrameLayout(this);
        cover.setBackgroundColor(android.graphics.Color.BLACK);
        setContentView(cover);
    }
}
