package com.alroy.beatdrop;

import java.io.IOException;
import java.net.URI;

/** Owned by one delivery ViewModel and used only by its serial I/O executor. */
final class DriveLinkAttempt {
    private volatile String permissionConfirmedFor;

    boolean viewingPermissionConfirmedFor(String fileId) {
        return fileId != null && fileId.equals(permissionConfirmedFor);
    }

    URI finish(DriveVideoUpload.Transport transport, String fileId) throws IOException {
        if (!viewingPermissionConfirmedFor(fileId)) {
            DriveVideoUpload.grantViewPermission(transport, fileId);
            permissionConfirmedFor = fileId;
        }
        // Retrying a failed metadata read must not repeat a confirmed write.
        return DriveVideoUpload.confirmedViewingLink(transport, fileId);
    }
}
