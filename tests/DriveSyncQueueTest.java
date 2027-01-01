package com.alroy.beatdrop;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Map;

/** Disposable synthetic data; exercises the actual queue and upload transport methods. */
public final class DriveSyncQueueTest {
    private static final String EMAIL = "synthetic@example.invalid";
    private static final String OTHER = "other@example.invalid";
    private static final String OWNER = "provider-owner";
    private static final String SHA = "df3f619804a92fdb4057192dc43dd748ea778adc52bc498ce80524c014b81119";
    private static final String FILE = "reserved-proof-id";
    private static final String SESSION = "https://www.googleapis.com/upload/drive/v3/files?upload_id=proof";
    private static final DriveSyncQueue.Selection VIDEO = new DriveSyncQueue.Selection(
            "content://media/external/video/media/1", "Prueba \"動画\" \\ clip", SHA, 4, "video/mp4");
    private static int checks;

    private static final class Memory implements DriveSyncQueue.Store {
        byte[] bytes;
        boolean loseWrite;
        @Override public byte[] read() { return bytes == null ? null : bytes.clone(); }
        @Override public void write(byte[] next) {
            if (!loseWrite) bytes = next.clone();
        }
    }

    private static final class Provider implements DriveVideoUpload.Transport {
        final String email, owner;
        int calls, abouts, creates, puts, generates;
        boolean complete, expired, wrongReceipt;
        Provider(String email, String owner) { this.email = email; this.owner = owner; }
        @Override public DriveVideoUpload.Response exchange(String method, URI url,
                Map<String, String> headers, byte[] body) throws IOException {
            calls++;
            String path = url.getRawPath();
            if (path.equals("/drive/v3/about")) {
                abouts++;
                return new DriveVideoUpload.Response(200, null, null, null, null, null, owner,
                        null, null, false, email, null, false, null);
            }
            if (expired) return new DriveVideoUpload.Response(401, null, null, null);
            if (path.endsWith("/generateIds")) {
                generates++;
                return new DriveVideoUpload.Response(200, null, null, null, null, FILE, null, null, null,
                        false, null, null, false, null);
            }
            if (method.equals("POST") && path.equals("/upload/drive/v3/files")) {
                creates++;
                return new DriveVideoUpload.Response(200, SESSION, null, null);
            }
            if (method.equals("PUT") && path.equals("/upload/drive/v3/files")) {
                if (body.length > 0) { puts++; complete = true; }
                return complete ? new DriveVideoUpload.Response(200, null, null, FILE)
                        : new DriveVideoUpload.Response(308, null, null, null);
            }
            if (path.equals("/drive/v3/files/" + FILE)) {
                if (!complete) return new DriveVideoUpload.Response(404, null, null, null);
                return new DriveVideoUpload.Response(200, null, null, FILE, null, null, null,
                        Long.toString(VIDEO.size()), wrongReceipt ? "b".repeat(64) : VIDEO.digest(),
                        true, null, VIDEO.mime(), true, null);
            }
            throw new AssertionError("Unexpected provider endpoint");
        }
    }

    @FunctionalInterface
    private interface Action { void run() throws IOException; }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
    private static void denied(Action action) throws IOException {
        try { action.run(); }
        catch (IOException expected) { checks++; return; }
        throw new AssertionError("Expected a safe failure");
    }

    private static DriveSyncQueue.Session connect(DriveSyncQueue queue, Provider provider) throws IOException {
        return queue.connect(queue.beginAccountSelection(), provider.email, provider);
    }
    private static DriveSyncQueue.Session reconnect(DriveSyncQueue queue, Provider provider) throws IOException {
        return queue.reconnect(queue.beginAccountSelection(), provider);
    }

    private static final ThreadLocal<DriveSyncQueue.JournalState> journal = new ThreadLocal<>();
    private static DriveSyncQueue.Job run(DriveSyncQueue queue, DriveSyncQueue.Session session,
            DriveSyncQueue.Selection selected, DriveSyncQueue.PrivateTransfer transfer) throws IOException {
        journal.remove();
        try {
            return queue.runOnce(session, selected, new java.io.ByteArrayInputStream(new byte[4]),
                    journal::get, transfer);
        } finally { journal.remove(); }
    }
    private static void persist(DriveSyncQueue.Selection selected, String id, String session, boolean complete) throws IOException {
        journal.set(new DriveSyncQueue.JournalState(receipt(selected, id), session, complete));
    }

    private static DriveSyncQueue.Reservation upload(DriveSyncQueue.Selection selected, DriveVideoUpload.Transport transport) throws IOException {
        String id = DriveVideoUpload.generateId(transport);
        persist(selected, id, null, false);
        DriveVideoUpload.Session session = DriveVideoUpload.begin(transport, selected.label(),
                selected.mime(), selected.size(), id);
        persist(selected, id, session.url().toString(), false);
        DriveVideoUpload.Progress progress = DriveVideoUpload.query(transport, session);
        String returned = progress.completed() ? progress.fileId() :
                DriveVideoUpload.append(transport, session, 0, new byte[4]).fileId();
        persist(selected, returned, null, true);
        return receipt(selected, returned);
    }

    private static DriveSyncQueue.Reservation receipt(DriveSyncQueue.Selection selected, String id) throws IOException {
        try {
            String owner = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(OWNER.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            return new DriveSyncQueue.Reservation(selected.video(), id, owner, selected.digest(),
                    selected.size(), selected.mime());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    public static void main(String[] args) throws IOException {
        selectedAndRestart();
        pausedAndRebound();
        staleCallbacksAndRace();
        disconnectInFlight();
        ambiguousAndExpired();
        rejectUnsafeProviderActions();
        reservationAndFingerprint();
        corruptionAndCapacity();
        System.out.println("DriveSyncQueueTest: " + checks + " assertions passed");
    }

    private static void selectedAndRestart() throws IOException {
        Memory disk = new Memory();
        Provider provider = new Provider(EMAIL, OWNER);
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Session s = connect(queue, provider);
        check(queue.rememberedAccount().email().equals(EMAIL), "Selected account was not retained");
        check(queue.admit(s, VIDEO).phase() == DriveSyncQueue.Phase.PENDING, "Queue not pending");
        check(queue.admit(s, VIDEO).equals(queue.localJobs().get(0)), "Duplicate selection not deduped");
        check(queue.localJobs().size() == 1 && provider.calls == 1, "Admit performed remote write");
        byte[] durable = disk.read();
        check(!new String(durable, java.nio.charset.StandardCharsets.ISO_8859_1).contains("upload_id"), "No session capability in queue");
        DriveSyncQueue fresh = new DriveSyncQueue(disk);
        check(fresh.rememberedAccount().email().equals(EMAIL) && fresh.localJobs().size() == 1,
                "Restart lost selected account/work");
        DriveSyncQueue.Session resumed = reconnect(fresh, provider);
        denied(() -> queue.jobs(s));
        DriveSyncQueue.Job result = run(fresh, resumed, VIDEO, DriveSyncQueueTest::upload);
        check(result.phase() == DriveSyncQueue.Phase.UPLOADED && FILE.equals(result.fileId()), "Exact receipt missing");
        check(provider.creates == 1 && provider.puts == 1 && provider.generates == 1, "Upload repeated");
        DriveSyncQueue reopened = new DriveSyncQueue(disk);
        DriveSyncQueue.Session finalSession = reconnect(reopened, provider);
        int before = provider.calls;
        check(run(reopened, finalSession, VIDEO, (v,t) -> { throw new AssertionError("Completed work repeated"); }).equals(result),
                "Completed state lost");
        check(provider.calls == before, "Completed work contacted provider");
        DriveSyncQueue.Selection modified = new DriveSyncQueue.Selection(VIDEO.video(), VIDEO.label(),
                "b".repeat(64), VIDEO.size(), VIDEO.mime());
        denied(() -> reopened.admit(finalSession, modified));
    }

    private static void pausedAndRebound() throws IOException {
        Memory disk = new Memory();
        Provider p = new Provider(EMAIL, OWNER);
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Session initial = connect(queue, p);
        queue.admit(initial, VIDEO);
        queue.disconnect();
        check(queue.rememberedAccount() == null && queue.localJobs().isEmpty(), "Disconnect exposed old account queue");
        denied(() -> run(queue, initial, VIDEO, DriveSyncQueueTest::upload));
        Provider other = new Provider(OTHER, "different-owner");
        DriveSyncQueue.Session different = connect(queue, other);
        check(queue.jobs(different).isEmpty(), "Rebind inherited prior person's jobs");
        denied(() -> queue.admit(different, VIDEO));
        DriveSyncQueue.Session same = connect(queue, p);
        check(queue.jobs(same).get(0).phase() == DriveSyncQueue.Phase.PAUSED, "Explicit disconnect did not pause");
        int before = p.calls;
        check(run(queue, same, VIDEO, DriveSyncQueueTest::upload).phase() == DriveSyncQueue.Phase.PAUSED
                && p.calls == before, "Rebind automatically resumed paused work");
        queue.resume(same, VIDEO);
        check(run(queue, same, VIDEO, DriveSyncQueueTest::upload).phase() == DriveSyncQueue.Phase.UPLOADED,
                "Explicit resume on same original account failed");
        DriveSyncQueue.Attempt stale = queue.beginAccountSelection();
        queue.disconnect();
        denied(() -> queue.connect(stale, EMAIL, p));
        check(queue.rememberedAccount() == null, "Late picker callback reconnected account");
    }

    private static void staleCallbacksAndRace() throws IOException {
        Memory disk = new Memory();
        Provider p = new Provider(EMAIL, OWNER);
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Attempt previous = queue.beginAccountSelection();
        DriveSyncQueue.Attempt newer = queue.beginAccountSelection();
        denied(() -> queue.connect(previous, EMAIL, p));
        DriveSyncQueue.Session s = queue.connect(newer, EMAIL, p);
        denied(() -> queue.connect(newer, EMAIL, p));
        queue.admit(s, VIDEO);
        queue.pause(s, VIDEO);
        queue.resume(s, VIDEO);
        denied(() -> run(queue, s, VIDEO, (selected, guarded) -> {
            queue.pause(s, selected);
            queue.resume(s, selected); // should not reauthorize already executing callback
            int before = p.calls;
            denied(() -> DriveVideoUpload.generateId(guarded));
            check(p.calls == before, "Cancelled worker reached provider after pause/resume");
            return receipt(selected, FILE);
        }));
        check(queue.jobs(s).get(0).phase() == DriveSyncQueue.Phase.PENDING, "Old callback changed rearmed job");
        denied(() -> run(queue, s, VIDEO, (selected, guarded) -> {
            queue.disconnect();
            int before = p.calls;
            denied(() -> DriveVideoUpload.generateId(guarded));
            check(p.calls == before, "Old worker reached provider after disconnect");
            return receipt(selected, FILE);
        }));
        check(queue.rememberedAccount() == null, "Old callback undid disconnect");
        DriveSyncQueue.Session s2 = connect(queue, p);
        check(queue.jobs(s2).get(0).phase() == DriveSyncQueue.Phase.PAUSED, "Old callback resurrected job");
        DriveSyncQueue.Attempt a = queue.beginAccountSelection();
        int calls = p.calls;
        Provider wrong = new Provider(EMAIL, "different-permission-id");
        denied(() -> queue.reconnect(a, wrong));
        check(wrong.abouts == 1 && p.calls == calls, "Wrong provider was allowed");
    }

    private static void await(java.util.concurrent.CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("Synthetic latch timed out");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException(stopped);
        }
    }

    private static void disconnectInFlight() throws IOException {
        Memory disk = new Memory();
        Provider delegate = new Provider(EMAIL, OWNER);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var disconnectStarted = new java.util.concurrent.CountDownLatch(1);
        var disconnected = new java.util.concurrent.CountDownLatch(1);
        DriveVideoUpload.Transport provider = (method, uri, headers, body) -> {
            if (uri.getPath().endsWith("/generateIds")) {
                entered.countDown();
                await(release);
            }
            return delegate.exchange(method, uri, headers, body);
        };
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Session session = queue.connect(queue.beginAccountSelection(), EMAIL, provider);
        queue.admit(session, VIDEO);
        var asyncFailure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread worker = new Thread(() -> {
            try {
                run(queue, session, VIDEO, (selected, guarded) -> {
                    DriveVideoUpload.generateId(guarded);
                    await(disconnected);
                    DriveVideoUpload.begin(guarded, selected.label(), selected.mime(), selected.size(), FILE);
                    throw new AssertionError("Old worker reached provider after disconnect");
                });
                asyncFailure.set(new AssertionError("Old worker completed after disconnect"));
            } catch (IOException expected) { /* stale session is rejected */ }
            catch (Throwable unexpected) { asyncFailure.set(unexpected); }
        });
        Thread stop = new Thread(() -> {
            try {
                disconnectStarted.countDown();
                queue.disconnect();
            } catch (IOException failure) { asyncFailure.set(failure); }
            finally { disconnected.countDown(); }
        });
        worker.start();
        try {
            await(entered);
            stop.start();
            await(disconnectStarted);
            check(disconnected.getCount() == 1, "Disconnect claimed completion with an admitted exchange still running");
            release.countDown();
            await(disconnected);
            try { worker.join(5000); stop.join(5000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException(interrupted); }
            check(!worker.isAlive() && !stop.isAlive() && asyncFailure.get() == null, "Worker/disconnect race failed");
            check(delegate.creates == 0 && queue.rememberedAccount() == null, "Stale provider create crossed disconnect");
        } finally {
            release.countDown();
            disconnected.countDown();
        }
    }

    private static void ambiguousAndExpired() throws IOException {
        Memory disk = new Memory();
        Provider p = new Provider(EMAIL, OWNER);
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Session s = connect(queue,p);
        queue.admit(s, VIDEO);
        denied(() -> run(queue, s, VIDEO, (selection, guarded) -> {
            DriveVideoUpload.generateId(guarded);
            throw new IOException("Fixture ambiguous result");
        }));
        check(queue.jobs(s).get(0).phase() == DriveSyncQueue.Phase.REVIEW, "Ambiguous operation retriable without review");
        int before = p.calls;
        check(run(queue, s, VIDEO, DriveSyncQueueTest::upload).phase() == DriveSyncQueue.Phase.REVIEW
                && p.calls == before, "Unattended retry of ambiguous work");
        queue.resume(s, VIDEO);
        denied(() -> run(queue, s, VIDEO, DriveSyncQueueTest::upload));
        check(p.calls == before, "Missing established journal was treated as a new video");
        authorizationAndReceipt();
    }

    private static void authorizationAndReceipt() throws IOException {
        Memory disk = new Memory();
        Provider p = new Provider(EMAIL, OWNER);
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Session s = connect(queue,p);
        queue.admit(s, VIDEO);
        p.expired = true;
        denied(() -> run(queue, s, VIDEO, DriveSyncQueueTest::upload));
        check(queue.localJobs().get(0).phase() == DriveSyncQueue.Phase.PENDING, "Expired token lost pending work");
        denied(() -> queue.jobs(s));
        p.expired = false;
        DriveSyncQueue.Session again = reconnect(queue,p);
        p.wrongReceipt = true;
        denied(() -> run(queue, again, VIDEO, DriveSyncQueueTest::upload));
        check(queue.jobs(again).get(0).phase() == DriveSyncQueue.Phase.REVIEW, "Wrong hash confirmed");
        int creates = p.creates;
        p.wrongReceipt = false;
        queue.resume(again, VIDEO);
        // Existing upload journal supplies exact reserved ID and observed file on recovery;
        // no new create is performed by the queue itself.
        DriveSyncQueue.JournalState completed = new DriveSyncQueue.JournalState(receipt(VIDEO, FILE), null, true);
        check(queue.runOnce(again, VIDEO, new java.io.ByteArrayInputStream(new byte[4]), () -> completed,
                (selection, guarded) -> receipt(selection, FILE)).phase() == DriveSyncQueue.Phase.UPLOADED,
                "Exact already-created receipt could not reconcile");
        check(p.creates == creates, "Queue initiated duplicate create");

        DriveSyncQueue.Selection second = new DriveSyncQueue.Selection("content://media/external/video/media/2",
                VIDEO.label(), VIDEO.digest(), VIDEO.size(), VIDEO.mime());
        queue.admit(again, second);
        int beforeWrong = p.calls;
        denied(() -> run(queue, again, second, (selection, guarded) -> receipt(VIDEO, FILE)));
        check(p.calls == beforeWrong && queue.jobs(again).get(1).phase() == DriveSyncQueue.Phase.REVIEW,
                "A receipt belonging to a different selection reached metadata verification");
    }

    private static void rejectUnsafeProviderActions() throws IOException {
        Memory disk = new Memory();
        Provider p = new Provider(EMAIL, OWNER);
        DriveSyncQueue q = new DriveSyncQueue(disk);
        DriveSyncQueue.Session s = connect(q,p);
        q.admit(s, VIDEO);
        denied(() -> run(q, s, VIDEO, (selected, guarded) -> {
            int before = p.calls;
            denied(() -> DriveVideoUpload.grantViewPermission(guarded, FILE));
            denied(() -> DriveVideoUpload.confirmedViewingLink(guarded, FILE));
            denied(() -> DriveVideoUpload.anyoneState(guarded, FILE));
            denied(() -> guarded.exchange("DELETE", URI.create("https://www.googleapis.com/drive/v3/files/" + FILE),
                    Map.of(), new byte[0]));
            denied(() -> DriveVideoUpload.begin(guarded, "Wrong label", selected.mime(), selected.size(), FILE));
            denied(() -> DriveVideoUpload.begin(guarded, selected.label(), selected.mime(), selected.size(), null));
            denied(() -> guarded.exchange("POST", URI.create("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id"),
                    Map.of("Content-Type", "application/json"), new byte[]{1}));
            denied(() -> guarded.exchange("PUT", URI.create(SESSION), Map.of("Content-Type", selected.mime(),
                    "Content-Range", "bytes 0-3/99"), new byte[4]));
            check(p.calls == before, "Unauthorized request reached provider");
            throw new IOException("Fixture ends");
        }));
    }

    private static void reservationAndFingerprint() throws IOException {
        Memory disk = new Memory();
        Provider p = new Provider(EMAIL, OWNER);
        DriveSyncQueue q = new DriveSyncQueue(disk);
        DriveSyncQueue.Session s = connect(q, p);
        q.admit(s, VIDEO);
        int before = p.calls;
        denied(() -> q.runOnce(s, VIDEO, new java.io.ByteArrayInputStream(new byte[]{1,0,0,0}),
                () -> null, (selected, guarded) -> { throw new AssertionError("Changed stage entered transfer"); }));
        check(p.calls == before, "Changed same-length stage contacted Drive");
        q.resume(s, VIDEO);
        denied(() -> run(q, s, VIDEO, (selected, guarded) -> {
            String exact = DriveVideoUpload.generateId(guarded);
            persist(selected, exact, null, false);
            int afterId = p.calls;
            denied(() -> DriveVideoUpload.begin(guarded, selected.label(), selected.mime(), selected.size(), "wrong-id"));
            denied(() -> DriveVideoUpload.verifiedComplete(guarded, "wrong-id", selected.size(), selected.digest(), selected.mime()));
            check(p.calls == afterId, "Wrong reserved ID reached Drive");
            DriveVideoUpload.Session actual = DriveVideoUpload.begin(guarded, selected.label(), selected.mime(), selected.size(), exact);
            persist(selected, exact, actual.url().toString(), false);
            int afterCreate = p.calls;
            DriveVideoUpload.Session wrong = new DriveVideoUpload.Session(URI.create(SESSION + "-wrong"), selected.mime(), selected.size());
            denied(() -> DriveVideoUpload.append(guarded, wrong, 0, new byte[4]));
            denied(() -> DriveVideoUpload.append(guarded, actual, 0, new byte[]{1,0,0,0}));
            check(p.calls == afterCreate && p.puts == 0, "Wrong session/changed same-length segment reached Drive");
            persist(selected, exact, wrong.url().toString(), false);
            denied(() -> DriveVideoUpload.append(guarded, wrong, 0, new byte[4]));
            check(p.calls == afterCreate, "Changed journal session escaped original provider witness");
            throw new IOException("Fixture ends");
        }));
        check(q.jobs(s).get(0).phase() == DriveSyncQueue.Phase.REVIEW, "Mutation mismatch did not hold");
    }

    private static void corruptionAndCapacity() throws IOException {
        Memory disk = new Memory();
        Provider provider = new Provider(EMAIL, OWNER);
        DriveSyncQueue queue = new DriveSyncQueue(disk);
        DriveSyncQueue.Session s = connect(queue, provider);
        byte[] before = disk.read();
        disk.loseWrite = true;
        denied(() -> queue.admit(s, VIDEO));
        check(Arrays.equals(before, disk.read()), "Write failure changed durable state");
        disk.loseWrite = false;
        for (int i = 1; i <= DriveSyncQueue.MAX_JOBS; i++)
            queue.admit(s, new DriveSyncQueue.Selection("content://media/external/video/media/" + i,
                    "video", SHA, 4, "video/mp4"));
        denied(() -> queue.admit(s, new DriveSyncQueue.Selection("content://media/external/video/media/100",
                "video", SHA, 4, "video/mp4")));
        check(queue.jobs(s).size() == DriveSyncQueue.MAX_JOBS, "Queue cap changed");
        disk.bytes = new byte[]{0,0,0,77};
        denied(queue::rememberedAccount);
    }
}
