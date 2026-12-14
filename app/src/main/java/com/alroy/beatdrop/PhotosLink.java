package com.alroy.beatdrop;

import java.net.URI;
import java.net.URISyntaxException;

/** Syntax check only: never claims ownership, backup or remote accessibility. */
final class PhotosLink {
    private PhotosLink() {}
    static String validate(String raw) {
        if (raw == null) throw new IllegalArgumentException("Missing link");
        String value = raw.trim();
        if (value.length() > 2048) throw new IllegalArgumentException("Link too long");
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || uri.getPort() != -1 || uri.getRawFragment() != null)
                throw new IllegalArgumentException("Invalid link");
            String host = uri.getHost();
            String path = uri.getRawPath();
            if ("photos.app.goo.gl".equalsIgnoreCase(host) && path.matches("/[A-Za-z0-9_-]+/?")
                    && uri.getRawQuery() == null) return value;
            if ("photos.google.com".equalsIgnoreCase(host) && path.matches("/share/[A-Za-z0-9_-]+/?")
                    && (uri.getRawQuery() == null || uri.getRawQuery().matches("key=[A-Za-z0-9_-]+")))
                return value;
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid link", e);
        }
        throw new IllegalArgumentException("Not a supported Google Photos share link");
    }
}
