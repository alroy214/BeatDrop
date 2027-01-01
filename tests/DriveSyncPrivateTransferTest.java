package com.alroy.beatdrop;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;

public final class DriveSyncPrivateTransferTest {
    private static final String EMAIL = "fixture@example.invalid";
    private static final String OWNER = "proof-owner";
    private static final String ID = "reserved-video";
    private static final String SESSION = "https://www.googleapis.com/upload/drive/v3/files?upload_id=private-proof";
    private static final byte[] DATA = new byte[1536 * 1024 + 33];
    private static int checks;

    private static final class Memory implements DriveSyncQueue.Store {
        byte[] bytes;
        java.util.concurrent.CountDownLatch writeEntered, writeRelease;
        @Override public byte[] read() { return bytes == null ? null : bytes.clone(); }
        @Override public void write(byte[] bytes) throws IOException {
            if (writeEntered != null) { writeEntered.countDown(); await(writeRelease); }
            this.bytes = bytes.clone();
        }
    }
    private static final class Journal implements DriveSyncPrivateTransfer.Journal {
        DriveSyncQueue.JournalState state;
        @Override public DriveSyncQueue.JournalState read() { return state; }
        @Override public void save(DriveSyncQueue.JournalState next) { state = next; }
    }

    private static final class Provider implements DriveVideoUpload.Transport {
        final Journal journal;
        final DriveSyncQueue.Selection selected;
        String providerOwner = OWNER;
        int identityReads;
        int generates, creates, dataPuts, queryPuts, metadata, offset, aclWrites;
        boolean loseCreate, loseSecondPut, invalidOffset;
        Provider(Journal journal, DriveSyncQueue.Selection selected) { this.journal = journal; this.selected = selected; }
        @Override public DriveVideoUpload.Response exchange(String method, URI uri, Map<String,String> headers, byte[] body)
                throws IOException {
            String path = uri.getPath();
            if (path.equals("/drive/v3/about")) {
                identityReads++;
                return new DriveVideoUpload.Response(200, null, null, null, null, null, providerOwner,
                        null, null, false, EMAIL, null, false, null);
            }
            if (path.endsWith("/generateIds")) {
                generates++;
                return new DriveVideoUpload.Response(200, null, null, null, null, ID, null,
                        null, null, false, null, null, false, null);
            }
            if (path.equals("/drive/v3/files/" + ID)) {
                metadata++;
                if (offset != DATA.length) return new DriveVideoUpload.Response(404, null, null, null);
                return new DriveVideoUpload.Response(200, null, null, ID, null, null, null,
                        Long.toString(DATA.length), selected.digest(), true, null, selected.mime(), true, null);
            }
            if ("POST".equals(method) && path.equals("/drive/v3/files/" + ID + "/permissions")) {
                aclWrites++;
                return new DriveVideoUpload.Response(200, null, null, "permission-id");
            }
            if ("POST".equals(method) && path.equals("/upload/drive/v3/files")) {
                creates++;
                check(journal.state != null && ID.equals(journal.state.reservation().id())
                        && journal.state.sessionUrl() == null, "Create lacks durable reservation");
                if (loseCreate) throw new IOException("Synthetic lost create response");
                return new DriveVideoUpload.Response(200, SESSION, null, null);
            }
            if ("PUT".equals(method) && SESSION.equals(uri.toString())) {
                check(journal.state != null && SESSION.equals(journal.state.sessionUrl()),
                        "PUT lacks durable exact session");
                if (body.length == 0) {
                    queryPuts++;
                    int reported = invalidOffset ? 1 : offset;
                    return new DriveVideoUpload.Response(308, null, reported == 0 ? null : "bytes=0-" + (reported-1), null);
                }
                dataPuts++;
                check(headers.get("Content-Range").equals("bytes " + offset + "-" + (offset+body.length-1) + "/" + DATA.length),
                        "Unexpected resumed range");
                check(Arrays.equals(body, Arrays.copyOfRange(DATA, offset, offset+body.length)), "Wrong selected bytes");
                if (loseSecondPut && dataPuts == 2) throw new IOException("Synthetic lost second response");
                offset += body.length;
                return offset == DATA.length ? new DriveVideoUpload.Response(200, null, null, ID)
                        : new DriveVideoUpload.Response(308, null, "bytes=0-" + (offset-1), null);
            }
            throw new AssertionError("Unexpected provider action");
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    @FunctionalInterface private interface Action { void run() throws IOException; }
    private static void denied(Action action) throws IOException {
        try { action.run(); } catch (IOException expected) { checks++; return; }
        throw new AssertionError("Expected safe failure");
    }
    private static String digest(byte[] data) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
    private static DriveSyncQueue.Selection selected() throws Exception {
        return new DriveSyncQueue.Selection("content://media/external/video/media/45", "test clip",
                digest(DATA), DATA.length, "video/mp4");
    }
    private static DriveSyncQueue.Session connect(DriveSyncQueue queue, Provider p) throws IOException {
        return queue.connect(queue.beginAccountSelection(), EMAIL, p);
    }
    private static DriveSyncQueue.Session reconnect(DriveSyncQueue queue, Provider p) throws IOException {
        return queue.reconnect(queue.beginAccountSelection(), p);
    }
    private static DriveSyncQueue.Job run(DriveSyncQueue q, DriveSyncQueue.Session s, DriveSyncQueue.Selection selected,
            Journal journal) throws IOException {
        return DriveSyncPrivateTransfer.run(q,s,selected,() -> new ByteArrayInputStream(DATA),journal);
    }
    public static void main(String[] args) throws Exception {
        for (int i=0;i<DATA.length;i++) DATA[i]=(byte)(i*31+(i/262144));
        resumeAfterLoss();
        ambiguousCreate();
        alteredSegment();
        unalignedOffset();
        manualOwnership();
        admissionCleanupRace();
        queuedCleanupRace();
        staleManualAuthorization();
        nonblockingTapContention();
        tapDuringStateWrite();
        originalTapOrdering();
        shareBinding();
        System.out.println("DriveSyncPrivateTransferTest: " + checks + " assertions passed");
    }
    private static void resumeAfterLoss() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal, selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected); p.loseSecondPut=true;
        denied(() -> run(q,s,selected,journal));
        check(p.offset==1024*1024 && p.creates==1 && p.generates==1, "First chunk must be committed");
        check(q.jobs(s).get(0).phase()==DriveSyncQueue.Phase.REVIEW, "Ambiguous result must stop");
        var restarted=new DriveSyncQueue(disk); var again=reconnect(restarted,p);
        check(run(restarted,again,selected,journal).phase()==DriveSyncQueue.Phase.REVIEW && p.dataPuts==2, "Unattended retry");
        restarted.resume(again,selected); p.loseSecondPut=false;
        var result=run(restarted,again,selected,journal);
        check(result.phase()==DriveSyncQueue.Phase.UPLOADED && ID.equals(result.fileId()), "Same-ID resume incomplete");
        check(p.offset==DATA.length && p.creates==1 && p.generates==1 && p.dataPuts==3 && journal.state.complete(),
                "Duplicate create or incorrect resumed chunk");
    }
    private static void ambiguousCreate() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected); p.loseCreate=true;
        denied(() -> run(q,s,selected,journal));
        check(q.jobs(s).get(0).createAttempted() && ID.equals(q.jobs(s).get(0).reservedId()), "POST intent not durable");
        var restarted=new DriveSyncQueue(disk); var again=reconnect(restarted,p);
        restarted.resume(again,selected); p.loseCreate=false;
        denied(() -> run(restarted,again,selected,journal));
        check(p.creates==1 && p.generates==1 && p.dataPuts==0, "Ambiguous create was repeated");
        // Losing the session journal must not erase the durable POST intent or permit a new reservation.
        journal.state=null; restarted.resume(again,selected); int count=p.metadata;
        denied(() -> run(restarted,again,selected,journal));
        check(p.metadata==count && p.generates==1 && p.creates==1, "Lost journal admitted a fresh reservation");
    }
    private static void manualOwnership() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal, selected); var q=new DriveSyncQueue(disk);
        check(DriveSyncOwnership.route(q, selected.video(), () -> "legacy", ignored -> "owned").equals("legacy")
                && disk.bytes==null, "Legacy route unexpectedly initialized queue");
        var s=connect(q,p);
        q.admit(s,selected); p.loseCreate=true;
        denied(() -> run(q,s,selected,journal));
        check(!DriveSyncOwnership.cleanup(q, selected.video(), () -> { throw new AssertionError("Owned stage was removed"); }),
                "Owned stage cleanup not blocked");
        var restarted=new DriveSyncQueue(disk); var again=reconnect(restarted,p); p.loseCreate=false;
        denied(() -> DriveSyncOwnership.route(restarted, selected.video(),
                () -> { throw new AssertionError("Manual retry escaped to legacy"); },
                job -> { restarted.resume(again,job.selection()); return run(restarted,again,job.selection(),journal); }));
        check(p.creates==1 && p.generates==1, "Manual retry repeated ambiguous create");
        journal.state=null; restarted.resume(again,selected);
        denied(() -> DriveSyncOwnership.route(restarted, selected.video(),
                () -> { throw new AssertionError("Lost journal escaped to legacy"); },
                job -> run(restarted,again,job.selection(),journal)));
        check(p.creates==1 && p.generates==1, "Lost journal created new reservation");
        restarted.disconnect();
        check(DriveSyncOwnership.route(restarted,selected.video(),() -> "legacy",ignored -> "owned").equals("owned")
                && !DriveSyncOwnership.cleanup(restarted,selected.video(),()->true), "Disconnect released stage ownership");
        disk.bytes=new byte[]{0,0,0,0};
        denied(() -> DriveSyncOwnership.route(restarted,selected.video(),
                ()->{throw new AssertionError("Unreadable queue fell back to legacy");},ignored->"owned"));
        denied(() -> DriveSyncOwnership.cleanup(restarted,selected.video(),
                ()->{throw new AssertionError("Unreadable queue deleted staging");}));
    }

    private static void admissionCleanupRace() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var admissionStarted=new java.util.concurrent.CountDownLatch(1);
        var admitted=new java.util.concurrent.CountDownLatch(1);
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread legacy=new Thread(() -> {
            try {
                DriveSyncOwnership.route(q,selected.video(),()->{
                    entered.countDown(); await(release); return true;
                },ignored->{throw new AssertionError("Legacy worker started already owned");});
            } catch(Throwable e) {failure.set(e);}
        });
        Thread queueAdmission=new Thread(() -> {
            admissionStarted.countDown();
            try { q.admit(s,selected); }
            catch(Throwable e) { failure.set(e); }
            finally { admitted.countDown(); }
        });
        legacy.start();
        try {
            await(entered); queueAdmission.start(); await(admissionStarted);
            check(admitted.getCount()==1,"Admission completed during legacy staging");
            release.countDown(); await(admitted); legacy.join(5000); queueAdmission.join(5000);
            check(failure.get()==null && !legacy.isAlive() && !queueAdmission.isAlive(),"Ownership race failed");
            check(!DriveSyncOwnership.cleanup(q,selected.video(),()->{throw new AssertionError("Owned stage deleted");}),
                    "Cleanup escaped after admission");
        } finally { release.countDown(); }
    }
    private static void queuedCleanupRace() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected);
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var cleanupStarted=new java.util.concurrent.CountDownLatch(1);
        var cleanupDone=new java.util.concurrent.CountDownLatch(1);
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread retry=new Thread(()->{
            try {
                DriveSyncOwnership.route(q,selected.video(),()->{throw new AssertionError("Queued retry escaped");},
                        job->{entered.countDown(); await(release); return run(q,s,job.selection(),journal);});
            } catch(Throwable e) {failure.set(e);}
        });
        Thread cleanup=new Thread(()->{
            cleanupStarted.countDown();
            try {
                if (DriveSyncOwnership.cleanup(q,selected.video(),()->{throw new AssertionError("Queued stage deleted");}))
                    throw new AssertionError("Cleanup accepted owned stage");
            } catch(Throwable e){failure.set(e);}
            finally{cleanupDone.countDown();}
        });
        retry.start();
        try {
            await(entered);cleanup.start();await(cleanupStarted);
            check(cleanupDone.getCount()==1,"Cleanup raced queued execution");
            release.countDown();await(cleanupDone);retry.join(5000);cleanup.join(5000);
            check(failure.get()==null && !retry.isAlive() && !cleanup.isAlive(),"Queued cleanup race failed");
            check(q.jobs(s).get(0).phase()==DriveSyncQueue.Phase.UPLOADED && p.creates==1,
                    "Queued retry failed after cleanup race");
        } finally {release.countDown();}
    }

    private static void await(java.util.concurrent.CountDownLatch latch) throws IOException {
        try { if (!latch.await(5,java.util.concurrent.TimeUnit.SECONDS)) throw new IOException("Fixture timeout"); }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    }

    private static void staleManualAuthorization() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var original=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,original);
        q.admit(s,selected);
        DriveSyncQueue.ManualAttempt stale=q.beginManualRetry(DriveSyncQueue.manualTap(selected.video(),true));
        check(original.identityReads==1,"Original tap unexpectedly contacted provider");
        q.disconnectOwned(selected.video());
        var sameAccountNewToken=new Provider(journal,selected);
        var reopened=new DriveSyncQueue(disk);
        var fresh=connect(reopened,sameAccountNewToken);
        var paused=reopened.jobs(fresh).get(0);
        check(paused.phase()==DriveSyncQueue.Phase.PAUSED,"Disconnect did not pause queued work");
        int oldReads=original.identityReads, newReads=sameAccountNewToken.identityReads;
        denied(() -> q.reconnectManual(stale,paused,EMAIL,original));
        denied(() -> q.reconnectManual(stale,paused,EMAIL,sameAccountNewToken));
        check(original.identityReads==oldReads && sameAccountNewToken.identityReads==newReads
                && reopened.jobs(fresh).get(0).phase()==DriveSyncQueue.Phase.PAUSED,
                "Stale original/different-token callback performed proof or rearmed paused work");
        denied(() -> reopened.reconnectManual(stale,paused,EMAIL,sameAccountNewToken));
        DriveSyncQueue.ManualAttempt newAction=reopened.beginManualRetry(DriveSyncQueue.manualTap(selected.video(),true));
        var pausedNow=reopened.lookupOwned(selected.video());
        var wrongToken=new Provider(journal,selected); wrongToken.providerOwner="wrong-owner";
        denied(() -> reopened.reconnectManual(newAction,pausedNow,EMAIL,wrongToken));
        check(wrongToken.identityReads==1,"Wrong token did not perform exact owner check");
        denied(() -> reopened.reconnectManual(newAction,pausedNow,EMAIL,sameAccountNewToken));
        check(sameAccountNewToken.identityReads==newReads,"Consumed wrong-token attempt was reused");
        DriveSyncQueue.ManualAttempt affirmative=reopened.beginManualRetry(DriveSyncQueue.manualTap(selected.video(),true));
        var current=reopened.reconnectManual(affirmative,reopened.lookupOwned(selected.video()),EMAIL,sameAccountNewToken);
        denied(() -> reopened.reconnectManual(affirmative,reopened.lookupOwned(selected.video()),EMAIL,sameAccountNewToken));
        reopened.resume(current,selected);
        check(run(reopened,current,selected,journal).phase()==DriveSyncQueue.Phase.UPLOADED,
                "Fresh affirmative same-owner retry failed");

        var secondDisk=new Memory(); var otherQueue=new DriveSyncQueue(secondDisk);
        var oldLegacy=otherQueue.beginManualRetry(DriveSyncQueue.manualTap(selected.video(),true));
        check(!oldLegacy.admitted() && secondDisk.bytes==null,"Legacy tap initialized queue");
        var otherProvider=new Provider(new Journal(),selected); var otherSession=connect(otherQueue,otherProvider);
        otherQueue.admit(otherSession,selected);
        denied(() -> otherQueue.consumeLegacy(oldLegacy,selected.video()));
        denied(() -> otherQueue.reconnectManual(oldLegacy,otherQueue.lookupOwned(selected.video()),EMAIL,otherProvider));
        check(otherProvider.identityReads==1,"Unadmitted tap gained queue authority later");
        denied(() -> otherQueue.beginManualRetry(DriveSyncQueue.manualTap(selected.video(),false)));
    }

    private static void nonblockingTapContention() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected);
        var pending=q.beginAccountSelection();
        var entered=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var tapDone=new java.util.concurrent.CountDownLatch(1);
        var captureStarted=new java.util.concurrent.CountDownLatch(1);
        var captureDone=new java.util.concurrent.CountDownLatch(1);
        var tap=new java.util.concurrent.atomic.AtomicReference<DriveSyncQueue.TapIntent>();
        var action=new java.util.concurrent.atomic.AtomicReference<DriveSyncQueue.ManualAttempt>();
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        DriveVideoUpload.Transport blocked=(method,uri,headers,bytes)->{
            entered.countDown(); await(release); return p.exchange(method,uri,headers,bytes);
        };
        Thread network=new Thread(()->{
            try { q.reconnect(pending,blocked); }
            catch(Throwable e) { failure.set(e); }
        });
        Thread ui=new Thread(()->{
            try { tap.set(DriveSyncQueue.manualTap(selected.video(),true)); }
            catch(Throwable e) { failure.set(e); }
            finally { tapDone.countDown(); }
        });
        Thread worker=new Thread(()->{
            captureStarted.countDown();
            try { action.set(q.beginManualRetry(tap.get())); }
            catch(Throwable e) { failure.set(e); }
            finally { captureDone.countDown(); }
        });
        network.start();
        try {
            await(entered); ui.start(); await(tapDone);
            check(tap.get()!=null && release.getCount()==1,"UI tap blocked on in-flight provider gate");
            worker.start(); await(captureStarted);
            check(captureDone.getCount()==1,"Durable capture happened while provider gate held");
            release.countDown();await(captureDone);network.join(5000);ui.join(5000);worker.join(5000);
            check(failure.get()==null && action.get()!=null && !worker.isAlive(),
                    "Worker capture could not follow unchanged provider read");
            var manual=q.reconnectManual(action.get(),q.lookupOwned(selected.video()),EMAIL,p);
            check(q.jobs(manual).get(0).phase()==DriveSyncQueue.Phase.PENDING,"Original valid capture did not connect");
        } finally {release.countDown();}
    }

    private static void tapDuringStateWrite() throws Exception {
        var selected=selected();var disk=new Memory();var journal=new Journal();
        var p=new Provider(journal,selected);var q=new DriveSyncQueue(disk);var s=connect(q,p);
        q.admit(s,selected);
        disk.writeEntered=new java.util.concurrent.CountDownLatch(1);
        disk.writeRelease=new java.util.concurrent.CountDownLatch(1);
        var finished=new java.util.concurrent.CountDownLatch(1);
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread transition=new Thread(()->{
            try {q.disconnectOwned(selected.video());}
            catch(Throwable e){failure.set(e);}
            finally{finished.countDown();}
        });
        transition.start();
        try {
            await(disk.writeEntered);
            var tap=DriveSyncQueue.manualTap(selected.video(),true);
            check(!tap.current() && disk.writeRelease.getCount()==1,"Tap sampled an uncommitted epoch as stable");
            disk.writeRelease.countDown();await(finished);transition.join(5000);
            check(failure.get()==null,"Blocked disconnect fixture failed");
            disk.writeEntered=null;disk.writeRelease=null;
            var fresh=connect(q,p);byte[] confirmed=disk.read();
            denied(()->q.beginManualRetry(tap));
            check(Arrays.equals(confirmed,disk.read()) && q.jobs(fresh).get(0).phase()==DriveSyncQueue.Phase.PAUSED,
                    "Tap during uncommitted state write minted a later epoch");
        } finally {if(disk.writeRelease!=null)disk.writeRelease.countDown();}
    }

    private static void originalTapOrdering() throws Exception {
        var selected=selected();var disk=new Memory();var journal=new Journal();
        var p=new Provider(journal,selected);var q=new DriveSyncQueue(disk);var s=connect(q,p);
        q.admit(s,selected);
        // A queued UI tap has no durable epoch until its worker; a later
        // disconnect and same-account reconnect must prevent delayed capture.
        var delayed=DriveSyncQueue.manualTap(selected.video(),true);
        q.disconnectOwned(selected.video());
        var same=connect(q,p);
        byte[] afterReconnect=disk.read();
        denied(()->q.beginManualRetry(delayed));
        check(Arrays.equals(afterReconnect,disk.read()) && q.jobs(same).get(0).phase()==DriveSyncQueue.Phase.PAUSED,
                "Delayed original tap minted a fresh epoch after reconnect");
        var older=DriveSyncQueue.manualTap(selected.video(),true);
        var newer=DriveSyncQueue.manualTap(selected.video(),true);
        denied(()->q.beginManualRetry(older));
        var action=q.beginManualRetry(newer);
        denied(()->q.beginManualRetry(newer));
        var manual=q.reconnectManual(action,q.lookupOwned(selected.video()),EMAIL,p);
        var cancelled=DriveSyncQueue.manualTap(selected.video(),true);
        cancelled.cancel();
        byte[] beforeCancel=disk.read();
        denied(()->q.beginManualRetry(cancelled));
        denied(()->q.jobs(manual));
        check(Arrays.equals(beforeCancel,disk.read()),"Cancelled tap changed durable state");
        var beforeStop=DriveSyncQueue.manualTap(selected.video(),true);
        DriveSyncQueue.TapIntent duringStop;
        try(var stop=DriveSyncQueue.disconnectTap()) {
            check(stop!=null,"Disconnect fence unavailable");
            denied(()->q.beginManualRetry(beforeStop));
            duringStop=DriveSyncQueue.manualTap(selected.video(),true);
            denied(()->q.beginManualRetry(duringStop));
        }
        denied(()->q.beginManualRetry(duringStop));
        var fresh=DriveSyncQueue.manualTap(selected.video(),true);
        var valid=q.beginManualRetry(fresh);
        var retry=q.reconnectManual(valid,q.lookupOwned(selected.video()),EMAIL,p);
        q.resume(retry,selected);
        check(run(q,retry,selected,journal).phase()==DriveSyncQueue.Phase.UPLOADED,
                "Fresh explicit attempt after stop and ordering fences failed");
    }

    private static void shareBinding() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected); run(q,s,selected,journal);
        check(p.aclWrites==0,"Private upload granted ACL");
        var binding=q.verifyUploaded(s,selected,journal);
        denied(() -> binding.guarded(selected.video(),"wrong-id",true));
        denied(() -> DriveVideoUpload.grantViewPermission(binding.guarded(selected.video(),ID,false),ID));
        check(p.aclWrites==0,"Read-only consent granted ACL");
        DriveVideoUpload.grantViewPermission(binding.guarded(selected.video(),ID,true),ID);
        check(p.aclWrites==1,"Separate exact permitted ACL path did not work");
        q.disconnect();
        denied(() -> binding.guarded(selected.video(),ID,true));
        var fresh=connect(q,p);
        denied(() -> binding.guarded(selected.video(),ID,true));
        check(p.aclWrites==1 && q.jobs(fresh).get(0).phase()==DriveSyncQueue.Phase.UPLOADED,
                "Old consent revived after rebind");
    }

    private static void alteredSegment() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected);
        byte[] changed=DATA.clone(); changed[512*1024]^=1;
        int[] opens={0};
        denied(() -> DriveSyncPrivateTransfer.run(q,s,selected,
                () -> new ByteArrayInputStream(opens[0]++==0 ? DATA : changed),journal));
        check(p.dataPuts==0 && q.jobs(s).get(0).phase()==DriveSyncQueue.Phase.REVIEW, "Changed same-length segment escaped");
    }
    private static void unalignedOffset() throws Exception {
        var selected=selected(); var disk=new Memory(); var journal=new Journal();
        var p=new Provider(journal,selected); var q=new DriveSyncQueue(disk); var s=connect(q,p);
        q.admit(s,selected); p.invalidOffset=true;
        denied(() -> run(q,s,selected,journal));
        check(p.dataPuts==0 && q.jobs(s).get(0).phase()==DriveSyncQueue.Phase.REVIEW,
                "Unaligned resumable offset reached a data PUT");
    }
}
