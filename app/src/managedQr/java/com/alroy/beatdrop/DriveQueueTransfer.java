package com.alroy.beatdrop;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Automatic Muse queue transfer (#57). When a Drive link is confirmed
 * and Muse is connected, the ready queue payload is uploaded as a
 * private (never shared) Drive file in the owner's own account, using
 * the same already-authorized drive.file session as the video upload.
 * Muse reads files matching {@link #FILE_PREFIX} through the owner's
 * connected Drive, matches each item by driveFileId, and asks before
 * any recipient send. Uploading this file sends nothing to recipients.
 */
final class DriveQueueTransfer {
    static final String FILE_PREFIX = "beatdrop-delivery-queue-";
    private static final URI CREATE = URI.create(
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id");
    private static final String BOUNDARY = "beatdrop-queue-transfer-boundary";

    private DriveQueueTransfer() {}

    static String fileName(long exportedAtMillis) {
        if (exportedAtMillis <= 0) throw new IllegalArgumentException("Missing export time");
        return FILE_PREFIX + exportedAtMillis + ".json";
    }

    static byte[] multipartBody(String json, long exportedAtMillis) {
        if (json == null || !json.contains("\"items\":[{"))
            throw new IllegalArgumentException("No ready queue items to transfer");
        String body = "--" + BOUNDARY + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + "{\"name\":\"" + fileName(exportedAtMillis)
                + "\",\"mimeType\":\"application/json\"}\r\n"
                + "--" + BOUNDARY + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + json + "\r\n"
                + "--" + BOUNDARY + "--\r\n";
        return body.getBytes(StandardCharsets.UTF_8);
    }

    /** Returns the private Drive file id; throws on any non-confirmation. */
    static String upload(DriveVideoUpload.Transport transport, String json,
            long exportedAtMillis) throws IOException {
        DriveVideoUpload.Response response = transport.exchange("POST", CREATE, Map.of(
                "Content-Type", "multipart/related; boundary=" + BOUNDARY),
                multipartBody(json, exportedAtMillis));
        if ((response.status() != 200 && response.status() != 201)
                || response.id() == null || response.id().isBlank())
            throw new IOException("Muse queue transfer not confirmed ("
                    + response.status() + ")");
        return response.id();
    }
}
