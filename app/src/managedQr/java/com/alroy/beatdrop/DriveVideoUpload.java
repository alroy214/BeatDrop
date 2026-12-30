package com.alroy.beatdrop;

import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One explicitly selected video through Drive API v3, using drive.file.
 * No OAuth token handling, UI, background files scan, or publication is implicit here.
 */
final class DriveVideoUpload {
    static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    static final int CHUNK_BYTES = 1024 * 1024;
    private static final String API = "https://www.googleapis.com";
    private static final String UPLOAD_PATH = "/upload/drive/v3/files";
    private static final URI CREATE = URI.create(API + UPLOAD_PATH + "?uploadType=resumable&fields=id");
    private static final Pattern RANGE = Pattern.compile("bytes=0-([0-9]{1,19})");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,200}");

    private DriveVideoUpload() {}

    record Response(int status, String location, String range, String id, String webViewLink,
                    String generatedId, String permissionId, String size, String sha256, boolean ownedByMe,
                    String email, String mimeType, boolean untrashed, String anyoneState) {
        Response(int status, String location, String range, String id) {
            this(status, location, range, id, null);
        }
        Response(int status, String location, String range, String id, String webViewLink) {
            this(status, location, range, id, webViewLink, null, null, null, null, false, null, null, false, null);
        }
        @Override public String toString() { return "Drive response (" + status + ")"; }
    }

    static final class AlreadyExists extends IOException {
        private static final long serialVersionUID = 1L;
        AlreadyExists() { super("Drive file already exists"); }
    }

    static String ownerPermissionId(Transport transport, String selectedEmail) throws IOException {
        Response r = transport.exchange("GET", URI.create(API + "/drive/v3/about?fields=user%28permissionId%2CemailAddress%29"),
                Map.of(), new byte[0]);
        if (r.status() != 200) throw status(r);
        if (selectedEmail == null || !selectedEmail.equalsIgnoreCase(r.email())
                || r.permissionId() == null || !ID.matcher(r.permissionId()).matches())
            throw new IOException("Drive account identity is unavailable");
        return r.permissionId();
    }

    static String generateId(Transport transport) throws IOException {
        Response r = transport.exchange("GET", URI.create(API + "/drive/v3/files/generateIds?count=1&space=drive&type=files"),
                Map.of(), new byte[0]);
        if (r.status() != 200) throw status(r);
        if (r.generatedId() == null || !ID.matcher(r.generatedId()).matches())
            throw new IOException("Drive did not reserve one file ID");
        return r.generatedId();
    }

    /** Only the exact pre-generated ID, bound account, size and digest can complete recovery. */
    static boolean verifiedComplete(Transport transport, String id, long size, String sha256, String mime) throws IOException {
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid Drive recovery ID");
        Response r = transport.exchange("GET", URI.create(API + "/drive/v3/files/" + id
                + "?fields=id%2Csize%2Csha256Checksum%2CownedByMe%2CmimeType%2Ctrashed"), Map.of(), new byte[0]);
        if (r.status() == 404) return false;
        if (r.status() != 200) throw status(r);
        if (!id.equals(r.id()) || !r.ownedByMe() || !r.untrashed() || !mime.equals(r.mimeType()) || !Long.toString(size).equals(r.size())
                || !sha256.equalsIgnoreCase(r.sha256()))
            throw new IOException("Drive recovery could not verify the exact file");
        return true;
    }

    static final class ExpiredSession extends IOException {
        private static final long serialVersionUID = 1L;

        ExpiredSession() { super("Drive upload session expired"); }
    }

    static final class AuthorizationExpired extends IOException {
        private static final long serialVersionUID = 1L;

        AuthorizationExpired() { super("Drive authorization expired"); }
    }

    interface Transport {
        Response exchange(String method, URI url, Map<String, String> headers, byte[] body)
                throws IOException;
    }

    // The session URI is a private capability, not a share link; don't log or serialize it to the QR.
    record Session(URI url, String mimeType, long totalBytes) {
        @Override public String toString() { return "Drive upload session"; }
    }
    record Progress(long acknowledgedBytes, String fileId) {
        boolean completed() { return fileId != null; }
    }

    static Session begin(Transport transport, String name, String mimeType, long totalBytes)
            throws IOException {
        return begin(transport, name, mimeType, totalBytes, null);
    }

    static Session begin(Transport transport, String name, String mimeType, long totalBytes, String id)
            throws IOException {
        if (id != null && !ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid reserved ID");
        if (name == null || name.isBlank() || name.length() > 255 || !mime(mimeType) || totalBytes < 1) {
            throw new IllegalArgumentException("Expected a named video with a known size");
        }
        byte[] metadata = ("{\"name\":" + quote(name) + (id == null ? "" : ",\"id\":" + quote(id)) + "}")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Response r = transport.exchange("POST", CREATE, Map.of(
                "Content-Type", "application/json; charset=UTF-8",
                "X-Upload-Content-Type", mimeType,
                "X-Upload-Content-Length", Long.toString(totalBytes)), metadata);
        if (id != null && r.status() == 409) throw new AlreadyExists();
        if (r.status() != 200 || r.location() == null) throw status(r);
        return new Session(validateLocation(r.location()), mimeType, totalBytes);
    }

    static Progress query(Transport transport, Session session) throws IOException {
        return send(transport, session, "bytes */" + session.totalBytes(), new byte[0], 0, session.totalBytes());
    }

    static Progress append(Transport transport, Session session, long offset, byte[] bytes)
            throws IOException {
        Objects.requireNonNull(bytes);
        long remaining = session.totalBytes() - offset;
        if (offset < 0 || offset >= session.totalBytes() || bytes.length < 1
                || bytes.length > CHUNK_BYTES || bytes.length > remaining
                || (bytes.length != remaining && bytes.length % (256 * 1024) != 0)) {
            throw new IllegalArgumentException("Invalid resumable video segment");
        }
        long sentThrough = offset + bytes.length;
        return send(transport, session, "bytes " + offset + "-" + (sentThrough - 1)
                + "/" + session.totalBytes(), bytes, offset, sentThrough);
    }

    private static Progress send(Transport transport, Session session, String contentRange,
            byte[] body, long minimum, long maximum) throws IOException {
        Response r = transport.exchange("PUT", validateLocation(session.url().toString()), Map.of(
                "Content-Type", session.mimeType(), "Content-Range", contentRange), body);
        if (r.status() == 200 || r.status() == 201) {
            if (maximum != session.totalBytes() || r.id() == null || !ID.matcher(r.id()).matches()) {
                throw new IOException("Drive did not return a valid completed video ID");
            }
            return new Progress(session.totalBytes(), r.id());
        }
        if (r.status() == 404) throw new ExpiredSession();
        if (r.status() != 308) throw status(r);
        long accepted = acknowledged(r.range());
        if (accepted < minimum || accepted > maximum || accepted >= session.totalBytes()) {
            throw new IOException("Drive upload progress was inconsistent");
        }
        return new Progress(accepted, null);
    }

    static String anyoneState(Transport transport, String fileId) throws IOException {
        if (!ID.matcher(fileId).matches()) throw new IllegalArgumentException("Invalid Drive ID");
        URI endpoint = URI.create(API + "/drive/v3/files/" + fileId
                + "/permissions?pageSize=100&fields=nextPageToken%2Cpermissions%28type%2Crole%2CallowFileDiscovery%29");
        Response response = transport.exchange("GET", endpoint, Map.of(), new byte[0]);
        if (response.status() != 200) throw status(response);
        if (!"ABSENT".equals(response.anyoneState()) && !"EXACT".equals(response.anyoneState()))
            throw new IOException("Drive share permission cannot be verified");
        return response.anyoneState();
    }

    /** Only after separate affirmative consent. Upload success alone never calls this method. */
    static void grantViewPermission(Transport transport, String fileId) throws IOException {
        if (fileId == null || !ID.matcher(fileId).matches()) throw new IllegalArgumentException("Invalid Drive file ID");
        URI endpoint = URI.create(API + "/drive/v3/files/" + fileId + "/permissions");
        byte[] policy = "{\"type\":\"anyone\",\"role\":\"reader\",\"allowFileDiscovery\":false}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Response r = transport.exchange("POST", endpoint, Map.of("Content-Type", "application/json"), policy);
        if ((r.status() != 200 && r.status() != 201) || r.id() == null || r.id().isBlank()) throw status(r);

    }

    static URI confirmedViewingLink(Transport transport, String fileId) throws IOException {
        if (fileId == null || !ID.matcher(fileId).matches()) throw new IllegalArgumentException("Invalid Drive file ID");
        URI endpoint = URI.create(API + "/drive/v3/files/" + fileId + "?fields=id%2CwebViewLink");
        Response result = transport.exchange("GET", endpoint, Map.of(), new byte[0]);
        if (result.status() != 200) throw status(result);
        if (!fileId.equals(result.id()) || result.webViewLink() == null) throw new IOException("Missing Drive viewing link");
        try {
            if (DeliveryLink.validate(result.webViewLink()).kind() != DeliveryLink.Kind.DRIVE) {
                throw new IOException("Invalid Drive viewing link");
            }
            URI link = URI.create(ManagedQr.providerLink(result.webViewLink()));
            if (!link.getRawPath().equals("/file/d/" + fileId + "/view")) {
                throw new IOException("Drive link references a different file");
            }
            return link;
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid Drive viewing link");
        }
    }

    private static long acknowledged(String range) throws IOException {
        if (range == null || range.isBlank()) return 0;
        Matcher m = RANGE.matcher(range);
        if (!m.matches()) throw new IOException("Invalid Drive byte range");
        try { return Math.addExact(Long.parseLong(m.group(1)), 1); }
        catch (ArithmeticException | NumberFormatException e) { throw new IOException("Invalid Drive byte range"); }
    }

    private static URI validateLocation(String raw) throws IOException {
        try {
            URI u = URI.create(raw);
            if (!"https".equals(u.getScheme()) || !"www.googleapis.com".equals(u.getHost())
                    || u.getPort() != -1 || u.getRawUserInfo() != null || u.getRawFragment() != null
                    || !UPLOAD_PATH.equals(u.getRawPath()) || u.getRawQuery() == null
                    || !u.getRawQuery().matches("(?:[^&]+&)*upload_id=[A-Za-z0-9_.%~-]+(?:&[^&]+)*")) {
                throw new IOException("Unexpected Drive upload endpoint");
            }
            return u;
        } catch (IllegalArgumentException e) { throw new IOException("Unexpected Drive upload endpoint"); }
    }

    private static IOException status(Response r) {
        if (r.status() == 401) return new AuthorizationExpired();
        return new IOException("Drive request failed (" + r.status() + ")");
    }
    private static boolean mime(String type) { return type != null && type.matches("video/[A-Za-z0-9.+-]{1,64}"); }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32) out.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int)c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
