package com.alroy.beatdrop;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Native, inert adapter: no caller, scheduler, UI, new storage scope or ACL.
 * Existing manual uploader uses the same class monitor around uploadOne. */
final class DriveSyncNativeRunner {
    private DriveSyncNativeRunner() {}

    static DriveSyncQueue queue(Context context) {
        return new DriveSyncQueue(new DriveSyncQueueStore(context));
    }

    /** Only call after the separate explicit persistent selected-video opt-in.
     * The exact immutable staging is created under the same Activity monitor before this call. */
    static DriveSyncQueue.Job admit(Context context, DriveSyncQueue queue, DriveSyncQueue.Session session,
            DriveSyncQueue.Selection selected) throws IOException {
        synchronized (DriveDeliveryActivity.class) {
            synchronized (DriveSyncOwnership.LOCK) {
                File staged = staged(context, selected);
                // Fingerprint on admission, not merely at upload time.
                try (java.io.InputStream stream = new FileInputStream(staged)) {
                    java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
                    byte[] bytes = new byte[65536]; long size = 0;
                    for (int n; (n = stream.read(bytes)) != -1;) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("Drive staging interrupted");
                        size += n;
                        if (size > selected.size()) throw new IOException("Drive stage changed");
                        sha.update(bytes, 0, n);
                    }
                    if (size != selected.size() || !selected.digest().equals(DriveUploadJournal.hex(sha.digest())))
                        throw new IOException("Drive stage changed");
                } catch (java.security.GeneralSecurityException unavailable) {
                    throw new IOException("Drive stage fingerprint unavailable", unavailable);
                }
                return queue.admit(session, selected);
            }
        }
    }

    private static File staged(Context context, DriveSyncQueue.Selection selected) throws IOException {
        File staged = new File(context.getNoBackupFilesDir(), "drive-video-" + DriveUploadJournal.hash(selected.video()));
        if (!staged.isFile() || staged.length() != selected.size())
            throw new IOException("Exact selected private staged file unavailable");
        return staged;
    }

    /** Inert until owner provides positive fresh-allocation proof and the user
     * explicitly confirms ongoing selected upload. No gallery inference. */
    static DriveSyncQueue.Session reserveSelected(Context context,DriveSyncQueue queue,
            DriveSyncQueue.SelectedAttempt attempt,String selectedEmail,DriveVideoUpload.Transport transport)throws IOException{
        synchronized(DriveDeliveryActivity.class){synchronized(DriveSyncOwnership.LOCK){
            return queue.reserveSelected(attempt,selectedEmail,transport,(selection,recovery)->
                    DriveSelectedStage.requireNoLegacy(context.getNoBackupFilesDir(),
                            DriveUploadJournal.hash(selection.video()),recovery));
        }}
    }

    /** Exact admitted private stage or PENDING job. No link, permission,
     * recipient, automatic chooser, or alternate URI. */
    static DriveSyncQueue.Job runSelected(Context context,DriveSyncQueue queue,DriveSyncQueue.Session session)throws IOException{
        synchronized(DriveDeliveryActivity.class){synchronized(DriveSyncOwnership.LOCK){
            DriveSyncQueue.Selection exact=queue.selectedPending(session);
            if(queue.hasSelectedLease(session)){
                exact=queue.selectedLease(session);
                String key=DriveUploadJournal.hash(exact.video());
                DriveSelectedStage.requireNoLegacy(context.getNoBackupFilesDir(),key,true);
                DriveSyncQueue.Selection selected=exact;
                File staged=DriveSelectedStage.stage(context.getNoBackupFilesDir(),key,selected,()->{
                    android.net.Uri uri=android.net.Uri.parse(selected.video());
                    if(!selected.mime().equals(context.getContentResolver().getType(uri)))
                        throw new IOException("Original selected video type changed");
                    return context.getContentResolver().openInputStream(uri);
                });
                try(FileInputStream stream=new FileInputStream(staged)){queue.materializeSelected(session,stream);}
            }
            return run(context,queue,session,exact);
        }}
    }

    record ManualAction(DriveSyncQueue queue, DriveSyncQueue.ManualAttempt attempt) {
        boolean explicitRetry() { return attempt.explicitRetry(); }
    }

    static ManualAction capture(Context context, DriveSyncQueue.TapIntent tap) throws IOException {
        DriveSyncQueue queue = queue(context);
        return new ManualAction(queue, queue.beginManualRetry(tap));
    }

    record ManualReceipt(String fileId, DriveSyncQueue.ShareBinding binding, boolean earlierPermission) {}

    /** Explicit manual retry of an already-admitted video; no new account, reservation or restaging. */
    static ManualReceipt retry(Context context, DriveSyncQueue queue, DriveSyncQueue.Job admitted,
            String selectedEmail, DriveVideoUpload.Transport transport, DriveSyncQueue.ManualAttempt attempt) throws IOException {
        synchronized (DriveDeliveryActivity.class) {
            synchronized (DriveSyncOwnership.LOCK) {
                DriveSyncQueue.Session session = queue.reconnectManual(attempt, admitted, selectedEmail, transport);
                if (admitted.phase() != DriveSyncQueue.Phase.UPLOADED) {
                    queue.resume(session, admitted.selection()); // only the affirmative retry path
                    DriveSyncQueue.Job result = run(context, queue, session, admitted.selection());
                    if (result.phase() != DriveSyncQueue.Phase.UPLOADED)
                        throw new IOException("Private upload not complete");
                }
                DriveSyncQueue.Selection selected = admitted.selection();
                DriveSyncQueue.ShareBinding binding = queue.verifyUploaded(session, selected,
                        () -> DriveSyncJournalReceipt.witness(context, selected));
                DriveUploadJournal.Entry entry = new DriveUploadJournal(context, selected.video()).read();
                if (entry == null || !entry.complete()) throw new IOException("Exact journal receipt unavailable");
                return new ManualReceipt(entry.id(), binding, !"NONE".equals(entry.permission()));
            }
        }
    }

    static DriveSyncQueue.Job run(Context context, DriveSyncQueue queue, DriveSyncQueue.Session session,
            DriveSyncQueue.Selection selected) throws IOException {
        synchronized (DriveDeliveryActivity.class) {
          synchronized (DriveSyncOwnership.LOCK) {
            queue.requireRunAdmission(session, selected);
            File staged = staged(context, selected);
            DriveUploadJournal journal = new DriveUploadJournal(context, selected.video());
            DriveSyncPrivateTransfer.Journal bridge = new DriveSyncPrivateTransfer.Journal() {
                @Override public DriveSyncQueue.JournalState read() throws IOException {
                    return DriveSyncJournalReceipt.witness(context, selected);
                }

                @Override public void save(DriveSyncQueue.JournalState state) throws IOException {
                    DriveSyncQueue.Reservation r = state.reservation();
                    DriveUploadJournal.Entry current = journal.read();
                    if (current != null) {
                        current.verify(r.owner(), r.digest(), r.size(), r.mime());
                        if (!current.id().equals(r.id()) || current.complete())
                            throw new IOException("Drive journal cannot replace established recovery");
                    }
                    journal.save(new DriveUploadJournal.Entry(r.owner(), r.digest(), r.size(), r.mime(),
                            r.id(), state.sessionUrl(), state.complete()));
                }
            };
            // Existing staged source remains until a separately approved retention policy.
            // No automatic restaging/deletion and no invocation of manual ACL recovery.
            return DriveSyncPrivateTransfer.run(queue, session, selected, () -> new FileInputStream(staged), bridge);
          }
        }
    }
}
