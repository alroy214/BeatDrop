package com.alroy.beatdrop;

import android.content.Context;
import android.content.Intent;

/** Opens the installed app without uploading or attaching a video. */
final class PhotosAdapter {
    static final String PACKAGE = "com.google.android.apps.photos";
    private PhotosAdapter() {}
    static Intent open(Context context) {
        return context.getPackageManager().getLaunchIntentForPackage(PACKAGE);
    }
    static Intent shareLink(String raw) {
        return new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, PhotosLink.validate(raw));
    }
}
