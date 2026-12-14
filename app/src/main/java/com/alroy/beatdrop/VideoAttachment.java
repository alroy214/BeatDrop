package com.alroy.beatdrop;

import java.util.regex.Pattern;

/** Only canonical video item URIs built by the local MediaStore match flow. */
final class VideoAttachment {
    private static final Pattern MEDIA_STORE_VIDEO =
            Pattern.compile("content://media/external/video/media/[0-9]{1,19}");

    private VideoAttachment() {}

    static boolean isLocalVideo(String uri) {
        return uri != null && MEDIA_STORE_VIDEO.matcher(uri).matches();
    }
}
