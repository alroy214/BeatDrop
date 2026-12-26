package com.alroy.beatdrop;

/**
 * Store build stub: only the intent-extra names the shared queue/home
 * code still references. The in-process provider automation of the
 * full build is not compiled into the store APK, and every call site
 * is gated on a module that can never load here.
 */
public final class XposedProviderActions {
    public static final String OP = "com.alroy.beatdrop.OP";
    public static final String NUMBER = "com.alroy.beatdrop.NUMBER";
    public static final String LINK = "com.alroy.beatdrop.LINK";
    public static final String PHOTOS = "create_photos_link";
    public static final String SEND = "submit_whatsapp_draft";
    public static final int PHOTOS_REQUEST = 81;
    public static final int WHATSAPP_REQUEST = 82;

    private XposedProviderActions() {}
}
