package com.alroy.beatdrop;

import java.util.regex.Pattern;

/** Shared recipient paths accept only the provider's canonical public-view URLs. */
final class VideoDeliveryLink {
    private static final Pattern DRIVE = Pattern.compile("https://drive\\.google\\.com/file/d/[A-Za-z0-9_-]{1,200}/view");
    private VideoDeliveryLink() {}
    static String requireDrive(String value) {
        if (value == null || !DRIVE.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid Drive video link");
        }
        return value;
    }
    static String validate(String value) {
        return value != null && DRIVE.matcher(value).matches() ? value : PhotosLink.validate(value);
    }
}
