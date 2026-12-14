package com.alroy.beatdrop;

import android.content.Intent;
import android.net.Uri;

final class WhatsAppAdapter {
    static final String PACKAGE = "com.alroy.beatdrop.fixture.whatsapp";
    static final String BUSINESS_PACKAGE = "com.alroy.beatdrop.fixture.business";
    private WhatsAppAdapter() {}
    static Intent draft(String number, String link, boolean business) {
        Uri target = new Uri.Builder().scheme("https").authority("wa.me")
                .appendPath(WhatsAppRecipient.digits(number))
                .appendQueryParameter("text", PhotosLink.validate(link)).build();
        return new Intent(Intent.ACTION_VIEW, target).setPackage(business ? BUSINESS_PACKAGE : PACKAGE);
    }
}
