package com.alroy.beatdrop;

import java.net.URI;

/** Pure fail-closed rules for a single explicitly requested provider action. */
final class ProviderActionPolicy {
    static final String PHOTOS = "com.alroy.beatdrop.fixture.photos";
    static final String WHATSAPP = "com.alroy.beatdrop.fixture.whatsapp";
    static final String BUSINESS = "com.alroy.beatdrop.fixture.business";
    private ProviderActionPolicy() {}
    static boolean owner(String name) {
        return "com.alroy.beatdrop".equals(name) || "com.alroy.beatdrop.preview".equals(name);
    }
    static boolean photos(String caller, String target) {
        return owner(caller) && VideoAttachment.isLocalVideo(target);
    }
    static boolean recipient(String displayed, String expected) {
        try { return WhatsAppRecipient.digits(displayed).equals(WhatsAppRecipient.digits(expected)); }
        catch (IllegalArgumentException e) { return false; }
    }
    static boolean draft(String caller, String url, String expectedNumber, String expectedLink) {
        if (!owner(caller) || url == null) return false;
        try {
            URI uri = URI.create(url);
            String number = WhatsAppRecipient.digits(expectedNumber);
            String link = PhotosLink.validate(expectedLink);
            return "https".equals(uri.getScheme()) && "wa.me".equals(uri.getHost())
                    && uri.getRawUserInfo() == null && uri.getPort() == -1 && uri.getFragment() == null
                    && ("/" + number).equals(uri.getRawPath())
                    && ("text=" + link).equals(uri.getQuery());
        } catch (IllegalArgumentException e) { return false; }
    }
    static boolean sameMessage(String displayed, String expected) {
        try { return PhotosLink.validate(expected).equals(displayed); }
        catch (IllegalArgumentException e) { return false; }
    }
}
