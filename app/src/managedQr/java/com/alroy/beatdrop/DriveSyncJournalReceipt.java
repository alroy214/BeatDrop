package com.alroy.beatdrop;

import android.content.Context;
import java.io.IOException;

/** Bridge only to the existing exact per-video encrypted recovery journal. */
final class DriveSyncJournalReceipt {
    private DriveSyncJournalReceipt() {}

    static DriveSyncQueue.JournalState witness(Context context, DriveSyncQueue.Selection selected) throws IOException {
        DriveUploadJournal.Entry entry = new DriveUploadJournal(context, selected.video()).read();
        if (entry == null) return null;
        return new DriveSyncQueue.JournalState(new DriveSyncQueue.Reservation(selected.video(),
                entry.id(), entry.owner(), entry.digest(), entry.size(), entry.mime()), entry.session(), entry.complete());
    }

    static DriveSyncQueue.Reservation confirmed(Context context, DriveSyncQueue.Selection selected,
            String returnedId) throws IOException {
        DriveUploadJournal.Entry entry = new DriveUploadJournal(context, selected.video()).read();
        if (entry == null || !entry.complete() || !entry.id().equals(returnedId)
                || !entry.digest().equals(selected.digest()) || entry.size() != selected.size()
                || !entry.mime().equals(selected.mime()))
            throw new IOException("Exact completed Drive reservation is unavailable");
        return new DriveSyncQueue.Reservation(selected.video(), entry.id(), entry.owner(), entry.digest(),
                entry.size(), entry.mime());
    }
}
