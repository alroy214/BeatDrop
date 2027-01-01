package com.alroy.beatdrop;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Objects;

/** Private-only execution of the existing reserve/create/query/append/reconcile protocol.
 * No automatic permission or share operations. Only the queue's guarded transport is used. */
final class DriveSyncPrivateTransfer {
    interface Journal extends DriveSyncQueue.JournalWitness {
        void save(DriveSyncQueue.JournalState state) throws IOException;
    }
    @FunctionalInterface
    interface Staged { InputStream open() throws IOException; }

    private DriveSyncPrivateTransfer() {}

    static DriveSyncQueue.Job run(DriveSyncQueue queue, DriveSyncQueue.Session session,
            DriveSyncQueue.Selection selected, Staged staged, Journal journal) throws IOException {
        Objects.requireNonNull(staged);
        Objects.requireNonNull(journal);
        String owner = queue.verifiedOwner(session);
        try (InputStream proof = staged.open()) {
            if (proof == null) throw new IOException("Selected staged video is unavailable");
            return queue.runOnce(session, selected, proof, journal,
                    (selection, guarded) -> transfer(selection, owner, staged, journal, guarded));
        }
    }

    private static DriveSyncQueue.Reservation transfer(DriveSyncQueue.Selection selected, String owner,
            Staged staged, Journal journal, DriveVideoUpload.Transport transport) throws IOException {
        DriveSyncQueue.JournalState entry = journal.read();
        if (entry == null) {
            var reservation = new DriveSyncQueue.Reservation(selected.video(), DriveVideoUpload.generateId(transport),
                    owner, selected.digest(), selected.size(), selected.mime());
            entry = persist(journal, new DriveSyncQueue.JournalState(reservation, null, false));
        }
        DriveSyncQueue.Reservation r = entry.reservation();
        if (!r.video().equals(selected.video()) || !r.owner().equals(owner) || !r.digest().equals(selected.digest())
                || r.size() != selected.size() || !r.mime().equals(selected.mime()))
            throw new IOException("Drive journal does not match the admitted video and owner");
        // A previously completed or session-less reservation is reconciled by exact ID.
        // The durable queue guard prevents another POST after prior create admission.
        if (entry.complete() || entry.sessionUrl() == null) {
            if (DriveVideoUpload.verifiedComplete(transport, r.id(), r.size(), r.digest(), r.mime()))
                return finish(journal, entry, r.id(), transport);
            if (entry.complete()) throw new IOException("Previously confirmed Drive file unavailable");
        }
        DriveVideoUpload.Session upload;
        if (entry.sessionUrl() == null) {
            try {
                upload = DriveVideoUpload.begin(transport, selected.label(), r.mime(), r.size(), r.id());
            } catch (DriveVideoUpload.AlreadyExists conflict) {
                return finish(journal, entry, r.id(), transport);
            }
            entry = persist(journal, new DriveSyncQueue.JournalState(r, upload.url().toString(), false));
        } else {
            try { upload = new DriveVideoUpload.Session(URI.create(entry.sessionUrl()), r.mime(), r.size()); }
            catch (IllegalArgumentException invalid) { throw new IOException("Invalid saved Drive session", invalid); }
        }

        try {
            DriveVideoUpload.Progress progress = DriveVideoUpload.query(transport, upload);
            if (progress.completed()) return finish(journal, entry, progress.fileId(), transport);
            long offset = progress.acknowledgedBytes();
            if (offset < 0 || offset >= r.size() || offset % (256 * 1024) != 0)
                throw new IOException("Unsafe resumable Drive offset; exact recovery required");
            try (InputStream bytes = staged.open()) {
                if (bytes == null) throw new IOException("Selected staged video is unavailable");
                skipExactly(bytes, offset);
                while (offset < r.size()) {
                    int size = (int)Math.min(DriveVideoUpload.CHUNK_BYTES, r.size() - offset);
                    byte[] chunk = readExactly(bytes, size);
                    progress = DriveVideoUpload.append(transport, upload, offset, chunk);
                    if (progress.completed()) return finish(journal, entry, progress.fileId(), transport);
                    if (progress.acknowledgedBytes() != offset + size)
                        throw new IOException("Interrupted Drive transfer");
                    offset = progress.acknowledgedBytes();
                }
            }
        } catch (DriveVideoUpload.ExpiredSession expired) {
            // Never clear the session or silently issue another create. The exact
            // file may exist despite expired resumable URL/lost final response.
            if (DriveVideoUpload.verifiedComplete(transport, r.id(), r.size(), r.digest(), r.mime()))
                return finish(journal, entry, r.id(), transport);
            throw expired;
        }
        throw new IOException("No exact Drive upload confirmation");
    }

    private static DriveSyncQueue.Reservation finish(Journal journal, DriveSyncQueue.JournalState state,
            String id, DriveVideoUpload.Transport transport) throws IOException {
        DriveSyncQueue.Reservation r = state.reservation();
        if (!r.id().equals(id) || !DriveVideoUpload.verifiedComplete(transport, id, r.size(), r.digest(), r.mime()))
            throw new IOException("Drive upload receipt is not verified");
        if (!state.complete()) persist(journal, new DriveSyncQueue.JournalState(r, null, true));
        DriveSyncQueue.JournalState confirmed = journal.read();
        if (confirmed == null || !confirmed.complete() || !r.equals(confirmed.reservation()))
            throw new IOException("Exact completed Drive journal is unavailable");
        return confirmed.reservation();
    }

    private static DriveSyncQueue.JournalState persist(Journal journal, DriveSyncQueue.JournalState state)
            throws IOException {
        journal.save(state);
        if (!state.equals(journal.read())) throw new IOException("Drive journal write not confirmed");
        return state;
    }

    private static void skipExactly(InputStream bytes, long offset) throws IOException {
        while (offset > 0) {
            long skipped = bytes.skip(offset);
            if (skipped > 0 && skipped <= offset) offset -= skipped;
            else if (skipped == 0 && bytes.read() != -1) offset--;
            else throw new IOException("Staged video cannot reach the exact offset");
        }
    }
    private static byte[] readExactly(InputStream bytes, int size) throws IOException {
        byte[] result = new byte[size];
        int at = 0;
        while (at < size) {
            int count = bytes.read(result, at, size - at);
            if (count <= 0) throw new IOException("Staged video was truncated");
            at += count;
        }
        return result;
    }
}
