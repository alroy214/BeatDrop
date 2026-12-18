package com.alroy.beatdrop;

import android.content.Intent;
import android.net.Uri;

/** User-mediated email draft; opening it confirms neither sending nor delivery. */
final class EmailAdapter {
    private EmailAdapter() {}

    static Intent draft(String email, String link, String subject, String body) {
        String address = DeliveryChannel.EMAIL.normalizeIdentifier(email);
        String url = DeliveryLink.validate(link).url();
        return new Intent(Intent.ACTION_SENDTO,
                Uri.fromParts("mailto", address, null))
                .putExtra(Intent.EXTRA_SUBJECT, subject)
                .putExtra(Intent.EXTRA_TEXT, body + "\n" + url);
    }
}
