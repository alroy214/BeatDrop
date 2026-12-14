package com.alroy.beatdrop;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/** User-mediated sharing; no implicit target, phone number, network or delivery claim. */
final class LocalShare {
    private LocalShare() {}
    static Intent intent(List<String> ids, CharSequence label) {
        VideoSelection selection = new VideoSelection(ids);
        if (ids.isEmpty() || selection.snapshot().size() != ids.size()) {
            throw new IllegalArgumentException("Empty, invalid or duplicate attachments");
        }
        ArrayList<Uri> uris = new ArrayList<>();
        for (String id : ids) uris.add(Uri.parse(id));
        Intent share = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                .setType("video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (uris.size() == 1) share.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        ClipData clips = ClipData.newRawUri(label, uris.get(0));
        for (int i = 1; i < uris.size(); i++) clips.addItem(new ClipData.Item(uris.get(i)));
        share.setClipData(clips);
        return share;
    }
}
