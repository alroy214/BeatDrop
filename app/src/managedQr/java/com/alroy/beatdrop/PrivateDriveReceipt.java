package com.alroy.beatdrop;

/** Activity-scoped, in-memory result; never serialize the access token or file ID. */
final class PrivateDriveReceipt {
    record Completed(String video, String fileId, String token) {
        @Override public String toString() {
            return "PrivateDriveReceipt.Completed";
        }
    }

    private Completed completed;

    void remember(String video, String fileId, String token) {
        if (video != null && fileId != null && token != null) {
            completed = new Completed(video, fileId, token);
        }
    }

    Completed forVideo(String video) {
        return completed != null && completed.video().equals(video) ? completed : null;
    }

    void expireToken(String video) {
        Completed receipt = forVideo(video);
        if (receipt != null) completed = new Completed(video, receipt.fileId(), null);
    }

    void clear() {
        completed = null;
    }
}
