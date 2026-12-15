package com.alroy.beatdrop;

import java.net.URI;

/** Pure fail-closed rules for a single explicitly requested provider action. */
final class ProviderActionPolicy {
    static final String PHOTOS = "com.google.android.apps.photos";
    static final String WHATSAPP = "com.whatsapp";
    static final String BUSINESS = "com.whatsapp.w4b";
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
        return draft(caller,url,expectedNumber,expectedLink,expectedLink);
    }
    static boolean draft(String caller, String url, String expectedNumber, String expectedLink, String expectedMessage) {
        if (!owner(caller) || url == null) return false;
        try {
            URI uri = URI.create(url);
            String number = WhatsAppRecipient.digits(expectedNumber);
            String message = ShareMessage.validate(expectedMessage,expectedLink);
            return "https".equals(uri.getScheme()) && "wa.me".equals(uri.getHost())
                    && uri.getRawUserInfo() == null && uri.getPort() == -1 && uri.getFragment() == null
                    && ("/" + number).equals(uri.getRawPath())
                    && ("text=" + message).equals(uri.getQuery());
        } catch (IllegalArgumentException e) { return false; }
    }
    static boolean sameMessage(String displayed, String expected) {
        return sameMessage(displayed,expected,expected);
    }
    static boolean sameMessage(String displayed, String link, String expected) {
        try { return ShareMessage.validate(expected,link).equals(displayed); }
        catch (IllegalArgumentException e) { return false; }
    }
}
