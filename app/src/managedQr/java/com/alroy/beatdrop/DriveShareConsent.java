package com.alroy.beatdrop;

import java.util.Objects;

/** One link-creation confirmation for the exact previously reviewed Drive file. */
final class DriveShareConsent {
    private final String fileId;
    private boolean used;

    DriveShareConsent(String fileId) {
        this.fileId = Objects.requireNonNull(fileId);
    }

    void confirmFor(String currentFileId, Runnable createLink) {
        if (used || !fileId.equals(currentFileId)) return;
        used = true;
        createLink.run();
    }
}
