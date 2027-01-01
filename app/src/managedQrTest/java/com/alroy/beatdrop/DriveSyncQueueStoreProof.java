package com.alroy.beatdrop;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** Disposable managed-QR test only, selected explicitly by drive_sync_store. */
final class DriveSyncQueueStoreProof {
    private DriveSyncQueueStoreProof() {}

    static void run(Context context) throws IOException {
        if (!"com.alroy.beatdrop.managedqr".equals(context.getPackageName()))
            throw new AssertionError("Drive queue proof requires a disposable managed-QR target");
        File file = new File(context.getNoBackupFilesDir(), "drive-sync-state-v1");
        File backup = new File(file.getPath() + ".bak");
        File temporary = new File(file.getPath() + ".new");
        String video = "content://media/external/video/media/190023487112409";
        File journal = new File(context.getNoBackupFilesDir(), "drive-upload-" + DriveUploadJournal.hash(video));
        File journalBackup = new File(journal.getPath() + ".bak");
        File journalTemp = new File(journal.getPath() + ".new");
        List<File> fixtures = List.of(file, backup, temporary, journal, journalBackup, journalTemp);
        if (fixtures.stream().anyMatch(File::exists))
            throw new AssertionError("Do not read or change an existing Drive queue fixture");

        final String alias = "beatdrop.drive.sync-queue.v1";
        java.security.KeyStore keys;
        try {
            keys = java.security.KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            if (keys.containsAlias(alias))
                throw new AssertionError("Do not read or change an established Drive queue key");
        } catch (java.security.GeneralSecurityException problem) {
            throw new IOException("Fixture cannot inspect its key", problem);
        }
        Throwable failure = null;
        try {
            DriveSyncQueue queue = new DriveSyncQueue(new DriveSyncQueueStore(context));
            String email = "fixture-drive@example.invalid";
            DriveVideoUpload.Transport fake = (method, uri, headers, body) -> {
                if (!"GET".equals(method) || !"/drive/v3/about".equals(uri.getPath()))
                    throw new AssertionError("Unexpected network-capable call");
                return new DriveVideoUpload.Response(200, null, null, null, null, null, "fixture-owner",
                        null, null, false, email, null, false, null);
            };
            DriveSyncQueue.Session session = queue.connect(queue.beginAccountSelection(), email, fake);
            DriveSyncQueue.Selection selected = new DriveSyncQueue.Selection(video, "fixture-video-name",
                    "a".repeat(64), 4, "video/mp4");
            queue.admit(session, selected);

            byte[] encrypted = Files.readAllBytes(file.toPath());
            String plaintextSearch = new String(encrypted, StandardCharsets.ISO_8859_1);
            if (plaintextSearch.contains(email) || plaintextSearch.contains(video)
                    || plaintextSearch.contains(selected.label()))
                throw new AssertionError("Drive queue is not encrypted");

            DriveSyncQueue reopened = new DriveSyncQueue(new DriveSyncQueueStore(context));
            if (!email.equals(reopened.rememberedAccount().email()) || reopened.localJobs().size() != 1
                    || !selected.equals(reopened.localJobs().get(0).selection()))
                throw new AssertionError("Account/selected queue not durable");

            String owner = reopened.rememberedAccount().owner();
            DriveUploadJournal exact = new DriveUploadJournal(context, video);
            var entry = new DriveUploadJournal.Entry(owner, selected.digest(), selected.size(), selected.mime(),
                    "fixture-reserved", null, false);
            exact.save(entry);
            expectDenied(() -> DriveSyncJournalReceipt.confirmed(context, selected, entry.id()));
            exact.save(entry.completed());
            expectDenied(() -> DriveSyncJournalReceipt.confirmed(context, selected, "different-reservation"));
            DriveSyncQueue.Reservation recovered = DriveSyncJournalReceipt.confirmed(context, selected, entry.id());
            if (!entry.id().equals(recovered.id()) || !owner.equals(recovered.owner()))
                throw new AssertionError("Exact journal reservation not recovered");

            if (!file.delete()) throw new IOException("Could not simulate missing state file");
            expectDenied(() -> new DriveSyncQueue(new DriveSyncQueueStore(context)).rememberedAccount());
            if (file.exists() || backup.exists() || temporary.exists())
                throw new AssertionError("Lost established queue was silently recreated");
            Files.write(file.toPath(), encrypted);
            if (!email.equals(new DriveSyncQueue(new DriveSyncQueueStore(context)).rememberedAccount().email()))
                throw new AssertionError("Exact restored state did not recover");
            encrypted[encrypted.length - 1] ^= 1;
            Files.write(file.toPath(), encrypted);
            expectDenied(() -> new DriveSyncQueue(new DriveSyncQueueStore(context)).rememberedAccount());
        } catch (IOException | RuntimeException | Error problem) {
            failure = problem;
            throw problem;
        } finally {
            IOException cleanup = null;
            for (File fixture : fixtures) {
                if (fixture.exists() && !fixture.delete()) {
                    IOException problem = new IOException("Could not clean synthetic fixture");
                    if (cleanup == null) cleanup = problem;
                    else cleanup.addSuppressed(problem);
                }
            }
            try { keys.deleteEntry(alias); }
            catch (java.security.GeneralSecurityException problem) {
                IOException keyCleanup = new IOException("Could not clean synthetic queue key", problem);
                if (cleanup == null) cleanup = keyCleanup;
                else cleanup.addSuppressed(keyCleanup);
            }
            if (cleanup != null) {
                if (failure != null) failure.addSuppressed(cleanup);
                else throw cleanup;
            }
        }
    }

    @FunctionalInterface
    private interface Action { void run() throws IOException; }
    private static void expectDenied(Action action) throws IOException {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Expected a fail-closed proof");
    }
}
