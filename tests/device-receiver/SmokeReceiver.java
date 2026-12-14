package com.alroy.beatdrop.testreceiver;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public final class SmokeReceiver extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView result = new TextView(this);
        try {
            result.setText(verify(getIntent()));
        } catch (Exception failure) {
            result.setText("RECEIVER FAILURE " + failure.getClass().getSimpleName()
                    + ": " + failure.getMessage());
        }
        setContentView(result);
    }

    private String verify(Intent intent) throws Exception {
        boolean single = Intent.ACTION_SEND.equals(intent.getAction());
        if (!single && !Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            throw new IllegalArgumentException("unexpected action");
        }
        Uri one = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        List<Uri> streams = single
                ? (one == null ? List.of() : List.of(one))
                : intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
        ClipData clip = intent.getClipData();
        if (streams == null || streams.size() != (single ? 1 : 2)
                || clip == null || clip.getItemCount() != streams.size()) {
            throw new IllegalArgumentException("unexpected item count");
        }
        List<String> digests = new ArrayList<>();
        for (int i = 0; i < streams.size(); i++) {
            Uri uri = streams.get(i);
            if (!"content".equals(uri.getScheme()) || !uri.equals(clip.getItemAt(i).getUri())) {
                throw new IllegalArgumentException("unexpected stream or ClipData URI");
            }
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IllegalStateException("unreadable stream");
                byte[] bytes = in.readNBytes(1024 * 1024 + 1);
                if (bytes.length == 0 || bytes.length > 1024 * 1024) {
                    throw new IllegalArgumentException("unexpected fixture size");
                }
                StringBuilder hex = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                    hex.append(Character.forDigit((b & 255) >> 4, 16));
                    hex.append(Character.forDigit(b & 15, 16));
                }
                digests.add(hex.toString());
            }
            verifyFrame(uri);
        }
        return "DECODED AND RECEIVED " + String.join(",", digests);
    }

    private void verifyFrame(Uri uri) throws Exception {
        try (MediaMetadataRetriever decoder = new MediaMetadataRetriever()) {
            decoder.setDataSource(this, uri);
            Bitmap frame = decoder.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) throw new IllegalStateException("no playable video frame");
            try {
                if (frame.getWidth() != 64 || frame.getHeight() != 64) {
                    throw new IllegalStateException("unexpected decoded frame size");
                }
            } finally {
                frame.recycle();
            }
        }
    }
}
