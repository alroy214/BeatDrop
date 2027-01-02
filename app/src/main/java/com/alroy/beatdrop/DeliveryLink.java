package com.alroy.beatdrop;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Syntax check only for delivery links: never claims ownership, backup,
 * sharing state or remote accessibility. Anyone with a provider link may
 * be able to view the media; revoking a resolver link does not revoke a
 * provider URL already copied.
 */
final class DeliveryLink {
    enum Kind { PHOTOS, DRIVE, RESOLVER }

    record Validated(Kind kind, String url) {}

    private DeliveryLink() {}

    private static boolean validDriveFileQuery(String query) {
        return query == null || query.matches("(?:usp=[A-Za-z0-9_-]{1,80}|resourcekey=[A-Za-z0-9_-]{1,200})")
                || query.matches("usp=[A-Za-z0-9_-]{1,80}&resourcekey=[A-Za-z0-9_-]{1,200}")
                || query.matches("resourcekey=[A-Za-z0-9_-]{1,200}&usp=[A-Za-z0-9_-]{1,80}");
    }

    static Validated validate(String raw) {
        if (raw == null) throw new IllegalArgumentException("Missing link");
        String value = raw.trim();
        if (value.isEmpty() || value.length() > 2048)
            throw new IllegalArgumentException("Invalid link");
        try {
            return new Validated(Kind.PHOTOS, PhotosLink.validate(value));
        } catch (IllegalArgumentException notPhotos) {
            // Fall through to Drive / resolver shapes below.
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid link", e);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                || uri.getPort() != -1 || uri.getRawFragment() != null
                || uri.getHost() == null)
            throw new IllegalArgumentException("Invalid link");
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        String query = uri.getRawQuery();
        if (host.equals("drive.google.com")) {
            boolean file = path.matches("/file/d/[A-Za-z0-9_-]{10,}/(view|preview)/?")
                    && validDriveFileQuery(query);
            boolean open = path.equals("/open")
                    && query != null && query.matches("id=[A-Za-z0-9_-]{10,}");
            if (file || open) return new Validated(Kind.DRIVE, value);
            throw new IllegalArgumentException("Not a supported Google Drive file link");
        }
        // Firebase opaque QR links are restricted to the exact official hosts.
        boolean canonicalQr = (host.equals("beatdrop.web.app") || host.equals("beatdrop.firebaseapp.com"))
                && path.matches("/(?:qr|v)/[A-Za-z0-9_-]{43}");
        boolean legacyQr = (host.equals("beatdrop-qr.web.app") || host.equals("beatdrop-qr.firebaseapp.com"))
                && path.matches("/v/[A-Za-z0-9_-]{43}");
        if (canonicalQr || legacyQr) {
            if (query != null) throw new IllegalArgumentException("Invalid resolver link");
            return new Validated(Kind.RESOLVER, value);
        }
        // Historical opaque resolver shapes on custom HTTPS hosts remain supported.
        if (path.matches("/v/[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
                || path.matches("/r/[A-Za-z0-9_-]{16,}")) {
            if (query != null) throw new IllegalArgumentException("Invalid resolver link");
            return new Validated(Kind.RESOLVER, value);
        }
        throw new IllegalArgumentException("Not a supported delivery link");
    }
}
