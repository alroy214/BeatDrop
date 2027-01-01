package com.alroy.beatdrop;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Durable, explicitly selected private-video work. No provider credential, link,
 * delivery recipient, permission intent or event/gallery enumeration is persisted.
 * All provider requests and connection changes share a process-wide admission
 * gate. Call from a worker, never the UI thread. The existing upload journal
 * must reserve an ID before any provider create and reconcile that exact ID.
 */
final class DriveSyncQueue {
    static final int MAX_JOBS = 32;
    static final long MAX_VIDEO_BYTES = 512L * 1024 * 1024;
    static final int MAX_STATE_BYTES = 131_072;
    private static final Object GATE = new Object();
    // UI may touch only these atomic in-memory fences; never the provider/disk gate.
    // All durable state writes invalidate the captured state generation before writing.
    private record StateGeneration(boolean stable) {}
    private static final java.util.concurrent.atomic.AtomicReference<StateGeneration> STATE_GENERATION =
            new java.util.concurrent.atomic.AtomicReference<>(new StateGeneration(true));
    private static final java.util.concurrent.atomic.AtomicReference<TapIntent> LATEST_TAP =
            new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicInteger DISCONNECT_PENDING =
            new java.util.concurrent.atomic.AtomicInteger();

    static final class TapIntent {
        private final StateGeneration generation;
        private final String video;
        private final boolean explicitRetry;
        private final boolean allowedAtTap;
        private boolean captured; // only under GATE
        private TapIntent(String video, boolean explicitRetry) {
            this.generation = STATE_GENERATION.get();
            this.allowedAtTap = generation.stable() && DISCONNECT_PENDING.get() == 0;
            this.video = video;
            this.explicitRetry = explicitRetry;
        }
        boolean current() { return allowedAtTap && LATEST_TAP.get() == this && DISCONNECT_PENDING.get() == 0; }
        void cancel() { LATEST_TAP.compareAndSet(this, null); }
        @Override public String toString() { return "Original Drive tap intent"; }
    }

    /** Immediate/nonblocking main-thread snapshot. No store, keystore, lock or provider. */
    static TapIntent manualTap(String video, boolean explicitRetry) {
        TapIntent tap = new TapIntent(video, explicitRetry);
        LATEST_TAP.set(tap);
        return tap;
    }

    /** Explicit disconnect starts ordering immediately, before its durable worker.
     * Other manual tap captures wait/fail closed until the pending stop completes. */
    static final class DisconnectIntent implements AutoCloseable {
        private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        private DisconnectIntent() {
            DISCONNECT_PENDING.incrementAndGet();
            LATEST_TAP.set(null);
            STATE_GENERATION.set(new StateGeneration(true));
        }
        @Override public void close() {
            if (closed.compareAndSet(false, true)) DISCONNECT_PENDING.decrementAndGet();
        }
    }
    static DisconnectIntent disconnectTap() { return new DisconnectIntent(); }

    private static Claim activeWorker;
    private static final class Claim {
        final String video;
        boolean cancelled;
        Claim(String video) { this.video = video; }
    }
    private final Store store;

    interface Store {
        /** Null means positively absent; corrupt or unreadable must throw. */
        byte[] read() throws IOException;
        /** Atomic, durable replacement; never silently discard the old state. */
        void write(byte[] bytes) throws IOException;
    }

    enum Phase { PENDING, PAUSED, REVIEW, UPLOADED }

    record Selection(String video, String label, String digest, long size, String mime) {
        Selection {
            if (!VideoAttachment.isLocalVideo(video) || label == null || label.isBlank()
                    || label.length() > 255 || !hash(digest) || size < 1 || size > MAX_VIDEO_BYTES
                    || mime == null || !mime.matches("video/[A-Za-z0-9.+-]{1,64}"))
                throw new IllegalArgumentException("Invalid selected video");
        }
        @Override public String toString() { return "Selected Drive video"; }
    }

    record Job(Selection selection, String owner, Phase phase, String fileId, String reservedId, boolean createAttempted, UUID ongoingConsent, UUID selectedAllocation) {
        Job(Selection selection,String owner,Phase phase,String fileId,String reservedId,boolean createAttempted){
            this(selection,owner,phase,fileId,reservedId,createAttempted,null,null);
        }
        Job {
            Objects.requireNonNull(selection);
            Objects.requireNonNull(phase);
            if (!hash(owner) || (phase == Phase.UPLOADED) != (fileId != null)
                    || (reservedId != null && !reservedId.matches("[A-Za-z0-9_-]{1,200}"))
                    || (ongoingConsent!=null&&selectedAllocation==null) || (createAttempted && reservedId == null) || (fileId != null && !fileId.equals(reservedId)))
                throw new IllegalArgumentException("Invalid Drive queue job");
        }
        Job phase(Phase next) { return new Job(selection, owner, next, null, reservedId, createAttempted,ongoingConsent,selectedAllocation); }
        Job reserve(String id, boolean attempted) {
            return new Job(selection, owner, phase, fileId, id, attempted,ongoingConsent,selectedAllocation);
        }
        Job stopOngoing(){return new Job(selection,owner,phase==Phase.PENDING?Phase.PAUSED:phase,fileId,reservedId,createAttempted,null,selectedAllocation);}
        @Override public String toString() { return "Drive queue job (" + phase + ")"; }
    }

    record Account(String email, String owner) {
        Account {
            if (!validEmail(email) || !hash(owner)) throw new IllegalArgumentException("Invalid Drive account");
            email = email.toLowerCase(Locale.ROOT);
        }
        @Override public String toString() { return "Remembered Drive account"; }
    }

    private record SelectedLease(Selection selection, Account account, UUID consent, UUID allocation, boolean active) {
        SelectedLease { Objects.requireNonNull(selection);Objects.requireNonNull(account);Objects.requireNonNull(consent);Objects.requireNonNull(allocation); }
        SelectedLease stop(){return new SelectedLease(selection,account,consent,allocation,false);}
    }
    private record State(UUID epoch, Account account, List<Job> jobs, List<SelectedLease> leases) {
        State {
            Objects.requireNonNull(epoch);
            jobs = List.copyOf(jobs);leases=List.copyOf(leases);
            if (jobs.size()+leases.size() > MAX_JOBS) throw new IllegalArgumentException("Drive queue capacity");
            var seen = new java.util.HashSet<String>();
            var allocations=new java.util.HashSet<UUID>();
            for (Job job : jobs) {
                if ((job.selectedAllocation()!=null&&!allocations.add(job.selectedAllocation()))||!seen.add(job.selection().video()) || (job.phase() == Phase.PENDING
                        && (account == null || !account.owner().equals(job.owner()))))
                    throw new IllegalArgumentException("Invalid Drive queue ownership");
            }
            for(var lease:leases)if(!seen.add(lease.selection().video())||!allocations.add(lease.allocation())
                  ||(lease.active()&&!lease.account().equals(account)))
                throw new IllegalArgumentException("Invalid selected URI lease");
        }
    }

    /** Snapshot the connection epoch before a user-started asynchronous account picker. */
    final class Attempt {
        private final UUID epoch;
        private final DriveSyncQueue origin = DriveSyncQueue.this;
        private boolean used;
        private Attempt(UUID epoch) { this.epoch = epoch; }
        @Override public String toString() { return "Drive connection attempt"; }
    }

    /** Single-use manual action captured before any picker/token callback.
     * The durable epoch is advanced off-main only if the original tap fence still matches. */
    final class ManualAttempt {
        private final DriveSyncQueue origin = DriveSyncQueue.this;
        private final TapIntent tap;
        private final String video;
        private final boolean explicitRetry;
        private final UUID epoch;
        private final Account account;
        private final Job job;
        private boolean used;
        private ManualAttempt(TapIntent tap, UUID epoch, Account account, Job job) {
            this.tap = tap; this.video = tap.video; this.explicitRetry = tap.explicitRetry; this.epoch = epoch;
            this.account = account; this.job = job;
        }
        boolean explicitRetry() { return explicitRetry; }
        boolean currentTap() { return tap.current(); }
        void cancel() { tap.cancel(); }
        boolean admitted() { return job != null; }
        boolean allowsEmail(String email) {
            return email != null && (!admitted() || account.email().equalsIgnoreCase(email));
        }
        @Override public String toString() { return "Original Drive manual action"; }
    }

    /** Worker-only durable capture before any authorization; a queued worker
     * cannot obtain a fresh epoch after a later state write, tap, or disconnect. */
    ManualAttempt beginManualRetry(TapIntent tap) throws IOException {
        synchronized (GATE) {
            requireOriginalTap(tap);
            if (tap.captured) throw new IOException("Drive tap already captured");
            tap.captured = true;
            if (!VideoAttachment.isLocalVideo(tap.video)) throw new IOException("Invalid selected Drive video");
            if (store.read() == null) {
                requireOriginalTap(tap);
                return new ManualAttempt(tap, null, null, null);
            }
            State state = load();
            requireOriginalTap(tap);
            if(lease(state,tap.video)!=null)throw new IOException("Selected URI reserved; recovery review required");
            Job job = find(state, tap.video);
            if (job == null) return new ManualAttempt(tap, null, null, null);
            Account account = state.account();
            if (account == null || !account.owner().equals(job.owner()))
                throw new IOException("Reconnect original Drive account before retry");
            if (!tap.explicitRetry && job.phase() != Phase.UPLOADED)
                throw new IOException("Link reconnect cannot resume private upload");
            State captured = new State(UUID.randomUUID(), account, state.jobs(),state.leases());
            requireOriginalTap(tap);
            save(captured);
            cancelClaim(null);
            if (!tap.current()) throw new IOException("Drive tap superseded during capture");
            return new ManualAttempt(tap, captured.epoch(), account, job);
        }
    }

    private static void requireOriginalTap(TapIntent tap) throws IOException {
        if (tap == null || !tap.current() || tap.generation != STATE_GENERATION.get())
            throw new IOException("Original Drive action changed before authorization");
    }

    void consumeLegacy(ManualAttempt attempt, String video) throws IOException {
        synchronized (GATE) {
            if (attempt == null || attempt.origin != this || attempt.used || !attempt.currentTap() || attempt.admitted()
                    || !attempt.video.equals(video) || lookupOwned(video) != null)
                throw new IOException("Original Drive action no longer matches legacy ownership");
            attempt.used = true;
        }
    }

    /** Consume the original affirmative action; never mint a new epoch on callback. */
    Session reconnectManual(ManualAttempt attempt, Job admitted, String selectedEmail,
            DriveVideoUpload.Transport provider) throws IOException {
        synchronized (GATE) {
            if (attempt == null || attempt.origin != this || attempt.used || !attempt.currentTap() || !attempt.admitted())
                throw new IOException("Original Drive retry action is stale");
            State state = load();
            if (!attempt.epoch.equals(state.epoch()) || !attempt.account.equals(state.account())
                    || !attempt.job.equals(admitted) || !attempt.job.equals(find(state, attempt.video))
                    || selectedEmail == null || !attempt.account.email().equalsIgnoreCase(selectedEmail))
                throw new IOException("Original Drive retry action is stale");
            attempt.used = true;
            if (!attempt.account.equals(identity(attempt.account.email(), provider)) || !attempt.currentTap())
                throw new IOException("Original Drive account or action changed");
            return new Session(state.epoch(), state.account(), provider, attempt.tap);
        }
    }

    /** Exact selected URI only. Never expose owner, receipt, other jobs, or account details. */
    enum ReconnectStatus { NONE, NEEDS_RECONNECT, CONNECTED_PAUSED, CONNECTED_COMPLETED, HELD_REVIEW, ACTIVE, UNAVAILABLE }

    ReconnectStatus localReconnectStatus(String video) throws IOException {
        synchronized (GATE) {
            if (!VideoAttachment.isLocalVideo(video)) return ReconnectStatus.UNAVAILABLE;
            byte[] bytes = store.read();
            if (bytes == null) return ReconnectStatus.NONE;
            State state = decodeState(bytes);
            Job job = find(state, video);
            SelectedLease held = lease(state, video);
            if (job == null && held == null) return ReconnectStatus.NONE;
            String owner = job != null ? job.owner() : held.account().owner();
            if (state.account() == null) return ReconnectStatus.NEEDS_RECONNECT;
            if (!owner.equals(state.account().owner())) return ReconnectStatus.UNAVAILABLE;
            if (held != null) {
                if (!held.account().equals(state.account())) return ReconnectStatus.UNAVAILABLE;
                return ReconnectStatus.HELD_REVIEW;
            }
            return switch (job.phase()) {
                case PENDING -> ReconnectStatus.ACTIVE;
                case UPLOADED -> ReconnectStatus.CONNECTED_COMPLETED;
                case PAUSED, REVIEW -> ReconnectStatus.CONNECTED_PAUSED;
            };
        }
    }

    /** Explicit connection-only action. Its tap cannot be used as an upload or share tap. */
    static final class ReconnectOffer {
        private final TapIntent tap;
        private ReconnectOffer(String video) { tap = manualTap(video, false); }
        void cancel() { tap.cancel(); }
        @Override public String toString() { return "Original Drive reconnect action"; }
    }

    /** Only the affirmative reconnect UI action may construct this offer. */
    static ReconnectOffer confirmReconnect(String video) throws IOException {
        if (!VideoAttachment.isLocalVideo(video)) throw new IOException("Invalid selected Drive video");
        return new ReconnectOffer(video);
    }

    final class ReconnectAttempt {
        private final DriveSyncQueue origin = DriveSyncQueue.this;
        private final ReconnectOffer offer;
        private final State snapshot;
        private final Job job;
        private final SelectedLease held;
        private boolean used;
        private ReconnectAttempt(ReconnectOffer offer, State snapshot, Job job, SelectedLease held) {
            this.offer = offer; this.snapshot = snapshot; this.job = job; this.held = held;
        }
        void cancel() { offer.cancel(); }
        @Override public String toString() { return "Captured Drive reconnect action"; }
    }

    /** Snapshot the exact admitted URI and owner before opening an account picker.
     * Never initializes storage, reveals another account, or changes the current queue. */
    ReconnectAttempt captureReconnect(ReconnectOffer offer) throws IOException {
        synchronized (GATE) {
            if (offer == null) throw new IOException("Original reconnect action required");
            TapIntent tap = offer.tap;
            requireOriginalTap(tap);
            if (tap.captured) throw new IOException("Reconnect unavailable");
            tap.captured = true;
            State state = loadExisting();
            Job job = find(state, tap.video);
            SelectedLease held = lease(state, tap.video);
            String owner = reconnectOwner(job, held);
            if (state.account() != null && !state.account().owner().equals(owner))
                throw new IOException("Reconnect unavailable");
            requireOriginalTap(tap);
            return new ReconnectAttempt(offer, state, job, held);
        }
    }

    private static String reconnectOwner(Job job, SelectedLease held) throws IOException {
        if (job != null && held == null && job.phase() != Phase.PENDING) return job.owner();
        if (job == null && held != null && !held.active()) return held.account().owner();
        throw new IOException("Reconnect unavailable");
    }

    /** Consume the explicit original reconnect after the existing account picker and
     * drive.file consent. The only provider operation is exact account identity GET.
     * Does not return a transfer Session, alter consent/phase, or re-arm any lease. */
    void completeReconnect(ReconnectAttempt attempt, String selectedEmail,
            DriveVideoUpload.Transport provider) throws IOException {
        synchronized (GATE) {
            if (attempt == null || attempt.origin != this || attempt.used)
                throw new IOException("Original reconnect action required");
            TapIntent tap = attempt.offer.tap;
            requireOriginalTap(tap);
            attempt.used = true;
            if (!validEmail(selectedEmail))
                throw new IOException("Reconnect unavailable");
            State before = loadExisting();
            if (!before.equals(attempt.snapshot))
                throw new IOException("Reconnect state changed");
            String owner = reconnectOwner(attempt.job, attempt.held);
            if (before.account() != null && (!owner.equals(before.account().owner())
                    || !before.account().email().equalsIgnoreCase(selectedEmail)))
                throw new IOException("Reconnect unavailable");
            if (attempt.held != null && !attempt.held.account().email().equalsIgnoreCase(selectedEmail))
                throw new IOException("Reconnect unavailable");
            requireOriginalTap(tap);
            Account verified = identity(selectedEmail, provider);
            requireOriginalTap(tap);
            if (!owner.equals(verified.owner())
                    || (attempt.held != null && !attempt.held.account().equals(verified))
                    || (before.account() != null && !before.account().equals(verified)))
                throw new IOException("Reconnect unavailable");
            if (!before.equals(loadExisting()))
                throw new IOException("Reconnect state changed");
            requireOriginalTap(tap);
            // An already-connected exact owner needs no durable write or unrelated cancellation.
            if (before.account() != null) return;
            save(new State(UUID.randomUUID(), verified, before.jobs(), before.leases()));
            cancelClaim(null);
            if (!tap.current()) throw new IOException("Reconnect action stopped during commit");
        }
    }

    /** User disconnect of this admitted account is durable, even when an
     * unrelated Activity held a pending manual authorization callback. */
    void disconnectOwned(String video) throws IOException {
        synchronized (GATE) {
            if(!VideoAttachment.isLocalVideo(video))throw new IOException("Invalid selected URI");
            if(store.read()==null)return;
            State state=load(); Job job=find(state,video); var held=lease(state,video);
            String owner=job!=null?job.owner():held!=null?held.account().owner():null;
            if(state.account()==null||!state.account().owner().equals(owner))return;
            save(new State(UUID.randomUUID(), null, pausePending(state.jobs()),stopLeases(state.leases())));
            cancelClaim(null);
        }
    }

    /** In-memory only: one actual provider-verified account and its session transport. */
    final class Session {
        private final UUID epoch;
        private final DriveSyncQueue origin = DriveSyncQueue.this;
        private boolean rejected;
        private final Account account;
        private final DriveVideoUpload.Transport provider;
        private final TapIntent manualTap;
        private final Selection privateSelection;
        private final DriveSelectedOpportunity.Ticket opportunity;
        private Session(UUID epoch, Account account, DriveVideoUpload.Transport provider) {
            this(epoch, account, provider, null);
        }
        private Session(UUID epoch, Account account, DriveVideoUpload.Transport provider, TapIntent manualTap) {
            this(epoch,account,provider,manualTap,null,null);
        }
        private Session(UUID epoch,Account account,DriveVideoUpload.Transport provider,TapIntent manualTap,
                Selection privateSelection,DriveSelectedOpportunity.Ticket opportunity){
            this.epoch=epoch;this.account=account;this.provider=provider;this.manualTap=manualTap;
            this.privateSelection=privateSelection;this.opportunity=opportunity;
        }
        @Override public String toString() { return "Verified Drive connection"; }
    }

    /** Read-back of the exact, completed existing per-video durable reservation. */
    record Reservation(String video, String id, String owner, String digest, long size, String mime) {
        Reservation {
            if (!VideoAttachment.isLocalVideo(video) || id == null || !id.matches("[A-Za-z0-9_-]{1,200}")
                    || !hash(owner) || !hash(digest) || size < 1 || size > MAX_VIDEO_BYTES
                    || mime == null || !mime.matches("video/[A-Za-z0-9.+-]{1,64}"))
                throw new IllegalArgumentException("Invalid Drive reservation receipt");
        }
        @Override public String toString() { return "Persisted Drive reservation receipt"; }
    }

    /** The existing encrypted journal, read afresh before every provider exchange. */
    record JournalState(Reservation reservation, String sessionUrl, boolean complete) {
        JournalState {
            Objects.requireNonNull(reservation);
            if (complete && sessionUrl != null) throw new IllegalArgumentException("Invalid journal session");
        }
        @Override public String toString() { return "Exact Drive journal state"; }
    }

    @FunctionalInterface
    interface JournalWitness { JournalState read() throws IOException; }

    /** Digest the selected source in bounded 256 KiB blocks, then check the
     * exact bytes handed to transport against those immutable digests. */
    private static final int BLOCK = 256 * 1024;
    private record StagedProof(List<byte[]> blocks) {
        static StagedProof read(Selection selected, InputStream source) throws IOException {
            Objects.requireNonNull(source);
            MessageDigest all = sha256();
            List<byte[]> blocks = new ArrayList<>();
            long remaining = selected.size();
            while (remaining > 0) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Drive stage proof cancelled");
                int length = (int)Math.min(BLOCK, remaining);
                byte[] bytes = new byte[length];
                int position = 0;
                while (position < length) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Drive stage proof cancelled");
                    int count = source.read(bytes, position, length - position);
                    if (count <= 0) throw new IOException("Staged video is truncated");
                    position += count;
                }
                all.update(bytes);
                blocks.add(sha256().digest(bytes));
                remaining -= length;
            }
            if (source.read() != -1 || !hex(all.digest()).equals(selected.digest()))
                throw new IOException("Staged video does not match selected fingerprint");
            return new StagedProof(List.copyOf(blocks));
        }
        boolean accepts(long total, String range, byte[] bytes) throws IOException {
            if (!exactRange(total, range, bytes.length)) return false;
            if (bytes.length == 0) return true;
            long start = Long.parseLong(range.substring(6, range.indexOf('-')));
            if (start % BLOCK != 0) return false;
            int block = (int)(start / BLOCK);
            for (int i = 0; i < bytes.length; i += BLOCK) {
                int length = Math.min(BLOCK, bytes.length - i);
                if (length != Math.min(BLOCK, total - start - i)) return false;
                MessageDigest digest = sha256();
                digest.update(bytes, i, length);
                if (!MessageDigest.isEqual(blocks.get(block++), digest.digest())) return false;
            }
            return true;
        }
    }

    private static MessageDigest sha256() throws IOException {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException failure) { throw new IOException("SHA-256 unavailable", failure); }
    }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) result.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return result.toString();
    }

    @FunctionalInterface
    interface PrivateTransfer {
        /**
         * Existing exact reservation/recovery path. Respect the admitted immutable selection.
         * Return the read-back from the completed per-video journal, not a provider ID alone.
         * Never start an ACL or recipient operation.
         */
        Reservation upload(Selection selected, DriveVideoUpload.Transport transport) throws IOException;
    }

    DriveSyncQueue(Store store) { this.store = Objects.requireNonNull(store); }

    Account rememberedAccount() throws IOException {
        synchronized (GATE) { return load().account(); }
    }

    Attempt beginAccountSelection() throws IOException {
        synchronized (GATE) {
            State previous = load();
            State next = new State(UUID.randomUUID(), previous.account(), previous.jobs(),previous.leases());
            save(next);
            cancelClaim(null);
            return new Attempt(next.epoch());
        }
    }

    /** Call only after affirmative account selection and drive.file consent. */
    Session connect(Attempt attempt, String selectedEmail, DriveVideoUpload.Transport provider) throws IOException {
        synchronized (GATE) {
            State before = load();
            if (attempt == null || attempt.origin != this || attempt.used || !before.epoch().equals(attempt.epoch) || !validEmail(selectedEmail))
                throw new IOException("Drive connection selection changed");
            attempt.used = true;
            Account verified = identity(selectedEmail, provider);
            if (verified.equals(before.account())) return new Session(before.epoch(), verified, provider);
            // Another account (or an explicit disconnect) never silently resumes old jobs.
            State next = new State(UUID.randomUUID(), verified, pausePending(before.jobs()),stopLeases(before.leases()));
            save(next);
            cancelClaim(null);
            return new Session(next.epoch(), verified, provider);
        }
    }

    /** Fresh nonpersisted token after ordinary restart/reconnect, no account change or re-consent. */
    Session reconnect(Attempt attempt, DriveVideoUpload.Transport provider) throws IOException {
        synchronized (GATE) {
            State state = load();
            if (attempt == null || attempt.origin != this || attempt.used || !state.epoch().equals(attempt.epoch) || state.account() == null)
                throw new IOException("Drive connection is not active");
            attempt.used = true;
            if (!state.account().equals(identity(state.account().email(), provider)))
                throw new IOException("Original Drive account required");
            return new Session(state.epoch(), state.account(), provider);
        }
    }

    /** Stops admission and invalidates all outstanding work/authorization callbacks. */
    void disconnect() throws IOException {
        synchronized (GATE) {
            State state = load();
            save(new State(UUID.randomUUID(), null, pausePending(state.jobs()),stopLeases(state.leases())));
            cancelClaim(null);
        }
    }

    /** Queue only the explicitly selected, immutable staged source; never enumerate media. */
    Job admit(Session session, Selection selected) throws IOException {
        synchronized (DriveSyncOwnership.LOCK) {
          synchronized (GATE) {
            State state = current(session);
            if(session.privateSelection!=null||lease(state,selected.video())!=null)
                throw new IOException("Selected URI reserved; recovery review required");
            Job existing = find(state, selected.video());
            if (existing != null) {
                // Journal identity is keyed by URI. A changed source or owner is not new work.
                if (!existing.owner().equals(session.account.owner()) || !existing.selection().equals(selected))
                    throw new IOException("Drive recovery belongs to a different selection");
                return existing;
            }
            if (state.jobs().size()+state.leases().size() >= MAX_JOBS) throw new IOException("Drive queue is full");
            Job queued = new Job(selected, session.account.owner(), Phase.PENDING, null, null, false);
            List<Job> jobs = new ArrayList<>(state.jobs());
            jobs.add(queued);
            save(new State(state.epoch(), state.account(), jobs,state.leases()));
            return queued;
          }
        }
    }

    private static SelectedLease lease(State state,String video){
        return state.leases().stream().filter(l->l.selection().video().equals(video)).findFirst().orElse(null);
    }
    private static List<SelectedLease> stopLeases(List<SelectedLease> leases){
        return leases.stream().map(SelectedLease::stop).collect(java.util.stream.Collectors.toList());
    }
    /** Trusted owner allocation evidence ONLY; historical URI/journal absence
     * is not proof. The existing arbitrary gallery picker cannot mint this. */
    record FreshSelection(UUID allocation,Selection exact){
        FreshSelection{Objects.requireNonNull(allocation);Objects.requireNonNull(exact);}
    }
    static final class SelectedOffer {
        private final TapIntent tap;private final FreshSelection fresh;private final UUID consent=UUID.randomUUID();
        private SelectedOffer(FreshSelection fresh){this.fresh=fresh;this.tap=manualTap(fresh.exact().video(),true);}
        void cancel(){tap.cancel();}
    }
    /** Default off; only the actual affirmative per-video consent creates a tap. */
    static SelectedOffer confirmSelected(FreshSelection fresh)throws IOException{
        if(fresh==null)throw new IOException("Trusted new selected source unavailable");
        return new SelectedOffer(fresh);
    }
    final class SelectedAttempt {
        private final DriveSyncQueue origin=DriveSyncQueue.this;private final SelectedOffer offer;
        private final UUID epoch;private boolean used;
        private SelectedAttempt(SelectedOffer offer,UUID epoch){this.offer=offer;this.epoch=epoch;}
    }
    /** Worker captures the original opt-in before launching a Google picker. */
    SelectedAttempt captureSelected(SelectedOffer offer)throws IOException{
        synchronized(GATE){
            if(offer==null)throw new IOException("Explicit selected consent unavailable");
            requireOriginalTap(offer.tap);
            if(offer.tap.captured)throw new IOException("Selected consent already captured");
            offer.tap.captured=true;
            State state=load();String video=offer.fresh.exact().video();
            var held=lease(state,video);
            if(find(state,video)!=null||(held!=null&&(held.active()||!held.selection().equals(offer.fresh.exact())
                    ||!held.allocation().equals(offer.fresh.allocation())))||!offer.tap.current())
                throw new IOException("Selected source already has recovery or consent changed");
            State next=new State(UUID.randomUUID(),state.account(),state.jobs(),state.leases());
            save(next);cancelClaim(null);
            if(!offer.tap.current())throw new IOException("Selected consent superseded");
            return new SelectedAttempt(offer,next.epoch());
        }
    }
    @FunctionalInterface interface LegacyAbsence {void requireAbsent(Selection exact,boolean existingLease)throws IOException;}
    /** Verify current explicitly picked account and durably reserve exact URI
     * before stage. Only identity GET occurs; no provider create before Job. */
    Session reserveSelected(SelectedAttempt attempt,String email,DriveVideoUpload.Transport provider,
            LegacyAbsence local)throws IOException{
        synchronized(DriveSyncOwnership.LOCK){synchronized(GATE){
            if(attempt==null||attempt.origin!=this||attempt.used||!attempt.offer.tap.current()||!validEmail(email))
                throw new IOException("Original selected consent stale");
            State state=load();var fresh=attempt.offer.fresh;var selected=fresh.exact();
            var held=lease(state,selected.video());
            if(!state.epoch().equals(attempt.epoch)||find(state,selected.video())!=null
                    ||(held!=null&&(held.active()||!held.selection().equals(selected)||!held.allocation().equals(fresh.allocation())
                                  ||!held.account().email().equalsIgnoreCase(email)))
                    ||state.leases().stream().anyMatch(l->l!=held&&l.allocation().equals(fresh.allocation()))
                    ||state.jobs().stream().anyMatch(j->fresh.allocation().equals(j.selectedAllocation()))
                    ||(held==null&&state.jobs().size()+state.leases().size()>=MAX_JOBS))
                throw new IOException("Selected source cannot be reserved");
            attempt.used=true;local.requireAbsent(selected,held!=null);
            if(!attempt.offer.tap.current())throw new IOException("Selected consent stopped");
            Account verified=identity(email,provider);
            if(!attempt.offer.tap.current()||(held!=null&&!held.account().equals(verified)))
                throw new IOException("Selected consent or original account changed");
            boolean same=verified.equals(state.account());
            var leases=new ArrayList<>(same?state.leases():stopLeases(state.leases()));
            if(held!=null)leases.removeIf(l->l.selection().video().equals(selected.video()));
            leases.add(new SelectedLease(selected,verified,attempt.offer.consent,fresh.allocation(),true));
            var next=new State(UUID.randomUUID(),verified,same?state.jobs():pausePending(state.jobs()),leases);
            save(next);cancelClaim(null);
            return new Session(next.epoch(),verified,provider,attempt.offer.tap,selected,null);
        }}
    }
    Selection selectedPending(Session session)throws IOException{
        synchronized(GATE){current(session);if(session.privateSelection==null)throw new IOException("Selected private session required");return session.privateSelection;}
    }
    boolean hasSelectedLease(Session session)throws IOException{
        synchronized(GATE){State state=current(session);return session.privateSelection!=null&&lease(state,session.privateSelection.video())!=null;}
    }
    Selection selectedLease(Session session)throws IOException{
        synchronized(GATE){
            var state=current(session);
            if(session.privateSelection==null)throw new IOException("Exact selected lease session required");
            var lease=lease(state,session.privateSelection.video());
            if(lease==null||!lease.active()||!lease.account().equals(session.account)||!lease.selection().equals(session.privateSelection))
                throw new IOException("Selected URI lease unavailable");
            return lease.selection();
        }
    }
    /** Stage only after durable reservation; materialize exact verified bytes in
     * one queue replacement. Crash leaves lease, never legacy fallback. */
    Job materializeSelected(Session session,InputStream staged)throws IOException{
        synchronized(DriveSyncOwnership.LOCK){
            Selection selected=selectedLease(session);
            StagedProof.read(selected,staged);
            synchronized(GATE){
                State state=current(session);var held=lease(state,selected.video());
                if(held==null||!held.active()||!held.selection().equals(selected)||!held.account().equals(session.account))
                    throw new IOException("Selected ownership changed");
                var leases=new ArrayList<>(state.leases());leases.remove(held);
                var job=new Job(selected,held.account().owner(),Phase.PENDING,null,null,false,held.consent(),held.allocation());
                var jobs=new ArrayList<>(state.jobs());jobs.add(job);
                save(new State(state.epoch(),state.account(),jobs,leases));return job;
            }
        }
    }

    final class PendingAttempt {
        private final DriveSyncQueue origin=DriveSyncQueue.this;private final UUID epoch;private final Account account;
        private final Selection selected;private final DriveSelectedOpportunity.Ticket ticket;private boolean used;
        private PendingAttempt(State state,Selection selected,DriveSelectedOpportunity.Ticket ticket){
            this.epoch=state.epoch();this.account=state.account();this.selected=selected;this.ticket=ticket;
        }
        String rememberedEmail(){return account.email();}
    }
    /** An event opportunity can only look up the exact visible URI, with no
     * chooser and no queue scan. PENDING only, not PAUSED/REVIEW/completed. */
    PendingAttempt capturePending(DriveSelectedOpportunity.Ticket ticket)throws IOException{
        synchronized(GATE){
            if(ticket==null||!ticket.claim()||DISCONNECT_PENDING.get()!=0||store.read()==null)
                throw new IOException("Selected opportunity unavailable");
            State state=load();if(state.account()==null)throw new IOException("Selected account not connected");
            var held=lease(state,ticket.video());var job=find(state,ticket.video());
            var selected=held!=null&&held.active()&&held.account().equals(state.account())?held.selection():
                job!=null&&job.phase()==Phase.PENDING&&job.ongoingConsent()!=null&&state.account().owner().equals(job.owner())?job.selection():null;
            if(selected==null||!ticket.valid())throw new IOException("Selected pending recovery unavailable");
            return new PendingAttempt(state,selected,ticket);
        }
    }
    /** Token callback may not authorize another user, reopen a chooser, or
     * silently resolve consent; caller supplies only already-granted token. */
    Session reconnectPending(PendingAttempt attempt,DriveVideoUpload.Transport provider)throws IOException{
        synchronized(GATE){
            if(attempt==null||attempt.origin!=this||attempt.used||!attempt.ticket.valid()||DISCONNECT_PENDING.get()!=0)
                throw new IOException("Selected opportunity stale");
            State state=load();var held=lease(state,attempt.selected.video());var job=find(state,attempt.selected.video());
            if(!attempt.epoch.equals(state.epoch())||!attempt.account.equals(state.account())
                    ||!(held!=null&&held.active()&&held.selection().equals(attempt.selected)&&held.account().equals(attempt.account)
                        ||job!=null&&job.phase()==Phase.PENDING&&job.ongoingConsent()!=null&&job.selection().equals(attempt.selected)
                           &&job.owner().equals(attempt.account.owner())))
                throw new IOException("Selected account or work changed");
            attempt.used=true;
            if(!attempt.account.equals(identity(attempt.account.email(),provider))||!attempt.ticket.valid()||DISCONNECT_PENDING.get()!=0)
                throw new IOException("Selected account or opportunity changed");
            return new Session(state.epoch(),state.account(),provider,null,attempt.selected,attempt.ticket);
        }
    }
    /** Explicit opt-out retains ownership and stops PENDING; never deletes or
     * releases a lease. Call with immediate disconnectTap fence off main. */
    void stopSelected(String video)throws IOException{
        synchronized(GATE){
            if(!VideoAttachment.isLocalVideo(video)||store.read()==null)return;
            State state=load();var held=lease(state,video);var job=find(state,video);
            if(held==null&& (job==null||job.ongoingConsent()==null))return;
            String owner=held!=null?held.account().owner():job.owner();
            if(state.account()!=null&&!state.account().owner().equals(owner))throw new IOException("Select original Drive account");
            var leases=new ArrayList<>(state.leases());if(held!=null){leases.remove(held);leases.add(held.stop());}
            var jobs=new ArrayList<>(state.jobs());if(job!=null){jobs.remove(job);jobs.add(job.stopOngoing());}
            save(new State(UUID.randomUUID(),state.account(),jobs,leases));cancelClaim(null);
        }
    }

    /** Internal ownership routing only. Never use to disclose other-account state. */
    Job lookupOwned(String video) throws IOException {
        synchronized (GATE) {
            if (!VideoAttachment.isLocalVideo(video)) throw new IOException("Invalid selected Drive video");
            if (store.read() == null) return null; // no state creation during legacy routing
            State state=load();
            if(lease(state,video)!=null)throw new IOException("Selected URI reserved; recovery review required");
            return find(state, video);
        }
    }

    String verifiedOwner(Session session) throws IOException {
        synchronized (GATE) { return current(session).account().owner(); }
    }

    /** In-memory original private-upload/session proof for separately confirmed link actions. */
    final class ShareBinding {
        private final Session session;
        private final Selection selected;
        private final String id;
        private ShareBinding(Session session, Selection selected, String id) {
            this.session = session; this.selected = selected; this.id = id;
        }
        DriveVideoUpload.Transport guarded(String video, String fileId, boolean allowGrant) throws IOException {
            if (!selected.video().equals(video) || !id.equals(fileId))
                throw new IOException("Drive share selection changed");
            synchronized (GATE) { requireCompleted(session, selected, id); }
            return (method, uri, headers, bytes) -> {
                synchronized (GATE) {
                    requireCompleted(session, selected, id);
                    if (!explicitShareExchange(id, allowGrant, method, uri, headers, bytes))
                        throw new IOException("Unapproved Drive link action");
                    return session.provider.exchange(method, uri, headers, bytes);
                }
            };
        }
        @Override public String toString() { return "Original Drive link session"; }
    }

    private static boolean explicitShareExchange(String id, boolean allowGrant, String method, URI uri,
            Map<String,String> headers, byte[] bytes) {
        if (uri == null || headers == null || bytes == null || !"https".equals(uri.getScheme())
                || !"www.googleapis.com".equals(uri.getHost()) || uri.getPort() != -1
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null) return false;
        String file = "/drive/v3/files/" + id, path = uri.getRawPath(), query = uri.getRawQuery();
        if ("GET".equals(method) && headers.isEmpty() && bytes.length == 0) {
            return ("/drive/v3/about".equals(path) && "fields=user%28permissionId%2CemailAddress%29".equals(query))
                    || (file.equals(path) && ("fields=id%2Csize%2Csha256Checksum%2CownedByMe%2CmimeType%2Ctrashed".equals(query)
                        || "fields=id%2CwebViewLink".equals(query)))
                    || ((file + "/permissions").equals(path)
                        && "pageSize=100&fields=nextPageToken%2Cpermissions%28type%2Crole%2CallowFileDiscovery%29".equals(query));
        }
        return allowGrant && "POST".equals(method) && (file + "/permissions").equals(path) && query == null
                && headers.equals(Map.of("Content-Type", "application/json"))
                && java.util.Arrays.equals(bytes, "{\"type\":\"anyone\",\"role\":\"reader\",\"allowFileDiscovery\":false}".getBytes(StandardCharsets.UTF_8));
    }

    /** Existing exact completed journal must be reverified; staging is not required. */
    ShareBinding verifyUploaded(Session session, Selection selected, JournalWitness journal) throws IOException {
        synchronized (GATE) {
            if(session==null||session.privateSelection!=null)throw new IOException("Separate explicit share reconnection required");
            State state = current(session);
            Job job = checkCompletedJob(state, session, selected);
            if (job.phase() != Phase.UPLOADED) throw new IOException("Drive upload is not completed");
            JournalState witness = journal.read();
            if (witness == null || !witness.complete() || !matches(witness.reservation(), selected, job.owner())
                    || !job.fileId().equals(witness.reservation().id())
                    || !DriveVideoUpload.verifiedComplete(session.provider, job.fileId(), selected.size(), selected.digest(), selected.mime()))
                throw new IOException("Exact completed Drive file unavailable");
            return new ShareBinding(session, selected, job.fileId());
        }
    }

    private void requireCompleted(Session session, Selection selected, String id) throws IOException {
        Job job = checkCompletedJob(current(session), session, selected);
        if (job.phase() != Phase.UPLOADED || !id.equals(job.fileId()))
            throw new IOException("Drive upload is no longer bound");
    }

    /** Local status while waiting for the remembered account's fresh token. No provider access. */
    List<Job> localJobs() throws IOException {
        synchronized (GATE) {
            State state = load();
            if (state.account() == null) return List.of();
            return List.copyOf(state.jobs().stream().filter(j -> j.owner().equals(state.account().owner()))
                    .collect(java.util.stream.Collectors.toList()));
        }
    }

    /** Read-only queue status for the current verified account. */
    List<Job> jobs(Session session) throws IOException {
        synchronized (GATE) {
            State state = current(session);
            return List.copyOf(state.jobs().stream().filter(j -> j.owner().equals(session.account.owner())).collect(java.util.stream.Collectors.toList()));
        }
    }

    /** After explicit pause/review confirmation only; preserve the same job/reservation. */
    void resume(Session session, Selection selected) throws IOException {
        synchronized (GATE) {
            if(session==null||session.privateSelection!=null)throw new IOException("Explicit affirmative manual retry required");
            State state = current(session);
            Job job = checkJob(state, session, selected);
            if (job.phase() == Phase.PENDING || job.phase() == Phase.UPLOADED) return;
            if(job.selectedAllocation()!=null&&(session.manualTap==null||!session.manualTap.explicitRetry
                    ||!selected.video().equals(session.manualTap.video)||!session.manualTap.current()))
                throw new IOException("Exact affirmative retry required for selected recovery");
            replace(state, job.phase(Phase.PENDING));
        }
    }

    void pause(Session session, Selection selected) throws IOException {
        synchronized (GATE) {
            State state = current(session);
            Job job = checkJob(state, session, selected);
            if (job.phase() == Phase.PENDING) {
                replace(state, job.phase(Phase.PAUSED));
                cancelClaim(selected.video());
            }
        }
    }

    /**
     * One worker at a time. Existing journal performs the same-ID recovery.
     * The exact result must also pass the real production metadata verifier.
     * Ambiguous/generic failures require review, not an unattended retry.
     * Expired authorization may reconnect, remaining bound to this account.
     */
    Job runOnce(Session session, Selection selected, InputStream staged, JournalWitness journal, PrivateTransfer transfer) throws IOException {
        Objects.requireNonNull(journal);
        Objects.requireNonNull(transfer);
        Claim claim = new Claim(selected.video());
        synchronized (GATE) {
            State state = current(session);
            Job job = checkJob(state, session, selected);
            if (job.phase() != Phase.PENDING) return job;
            if (activeWorker != null) throw new IOException("Drive worker already active");
            activeWorker = claim;
        }
        final class Admission {
            String id;
            String uploadSession;
            boolean generated;
            boolean createAttempted;
            StagedProof proof;
        }
        Admission admission = new Admission();
        DriveVideoUpload.Transport guarded = (method, url, headers, body) -> {
            synchronized (GATE) {
                State state = current(session);
                Job active = checkJob(state, session, selected);
                if (activeWorker != claim || claim.cancelled || active.phase() != Phase.PENDING)
                    throw new IOException("Drive upload is no longer admitted");
                byte[] immutableBody = body == null ? null : body.clone();
                if (!privateExchange(selected, method, url, headers, immutableBody)) throw new IOException("Non-upload action denied");
                JournalState witness = journal.read();
                if (witness != null) {
                    if (admission.id == null || !matches(witness.reservation(), selected, session.account.owner())
                            || !admission.id.equals(witness.reservation().id()))
                        throw new IOException("Drive journal reservation changed");
                    admission.id = witness.reservation().id();
                    if (!witness.complete() && !Objects.equals(admission.uploadSession, witness.sessionUrl()))
                        throw new IOException("Drive journal session changed");
                } else if (admission.id != null && !admission.generated) {
                    throw new IOException("Established Drive reservation disappeared");
                }
                String path = url.getRawPath();
                boolean generate = path.endsWith("/generateIds");
                if (generate && (witness != null || admission.id != null || admission.generated))
                    throw new IOException("Drive reservation already established");
                if (!generate && path.matches("/drive/v3/files/[A-Za-z0-9_-]{1,200}")
                        && (witness == null || !path.equals("/drive/v3/files/" + admission.id)))
                    throw new IOException("Drive read does not match reserved ID");
                if ("POST".equals(method)) {
                    if (witness == null || witness.complete() || witness.sessionUrl() != null
                            || admission.createAttempted || !admission.id.equals(createId(selected, immutableBody)))
                        throw new IOException("Drive create does not match durable reservation");
                    // Persist before the provider mutation; even an ambiguous crash/timeout
                    // cannot lead to a second POST after restart or explicit re-arm.
                    replace(state, active.reserve(admission.id, true));
                    admission.createAttempted = true;
                }
                if ("PUT".equals(method)) {
                    if (witness == null || witness.complete() || admission.uploadSession == null
                            || !admission.uploadSession.equals(url.toString())
                            || !admission.proof.accepts(selected.size(), headers.get("Content-Range"), immutableBody))
                        throw new IOException("Drive transfer does not match reserved session or staged fingerprint");
                }
                // Already-admitted exchange completes before disconnect reports success.
                DriveVideoUpload.Response response = session.provider.exchange(method, url, headers, immutableBody);
                if (generate && response.status() == 200) {
                    if (response.generatedId() == null || !response.generatedId().matches("[A-Za-z0-9_-]{1,200}"))
                        throw new IOException("Drive generated invalid reservation");
                    admission.id = response.generatedId();
                    replace(state, active.reserve(admission.id, false));
                    admission.generated = true;
                }
                if ("POST".equals(method) && response.status() == 200) {
                    if (response.location() == null) throw new IOException("Drive session missing");
                    admission.uploadSession = response.location();
                }
                return response;
            }
        };
        try {
            admission.proof = StagedProof.read(selected, staged);
            synchronized (GATE) {
                State state = current(session);
                Job active = checkJob(state, session, selected);
                if (activeWorker != claim || claim.cancelled || active.phase() != Phase.PENDING)
                    throw new IOException("Drive upload stopped");
                JournalState initial = journal.read();
                if (active.reservedId() != null && (initial == null || !active.reservedId().equals(initial.reservation().id())))
                    throw new IOException("Established Drive journal unavailable or changed");
                if (initial != null) {
                    if (!matches(initial.reservation(), selected, session.account.owner()))
                        throw new IOException("Initial Drive reservation does not match selection");
                    admission.id = initial.reservation().id();
                    admission.uploadSession = initial.sessionUrl();
                    // Unpinned preexisting manual journal could have already dispatched a POST.
                    admission.createAttempted = active.reservedId() == null || active.createAttempted();
                    if (active.reservedId() == null)
                        replace(state, active.reserve(admission.id, true));
                }
            }
            Reservation receipt = transfer.upload(selected, guarded);
            JournalState finalWitness = journal.read();
            if (!matches(receipt, selected, session.account.owner()) || !receipt.id().equals(admission.id) || finalWitness == null
                    || !finalWitness.complete() || !receipt.equals(finalWitness.reservation())
                    || !DriveVideoUpload.verifiedComplete(guarded, receipt.id(), selected.size(), selected.digest(), selected.mime()))
                throw new IOException("Private upload receipt is not verified");
            synchronized (GATE) {
                State state = current(session);
                Job job = checkJob(state, session, selected);
                if (claim.cancelled || job.phase() != Phase.PENDING) throw new IOException("Drive upload was paused");
                Job result = new Job(selected, job.owner(), Phase.UPLOADED, receipt.id(), receipt.id(), true,job.ongoingConsent(),job.selectedAllocation());
                replace(state, result);
                return result;
            }
        } catch (DriveVideoUpload.AuthorizationExpired expired) {
            // New token requires a fresh provider owner proof. No retries here.
            synchronized (GATE) { session.rejected = true; }
            throw expired;
        } catch (IOException | RuntimeException failure) {
            // Never turn ambiguous transport/writes into a new ID or automatic retry.
            try {
                synchronized (GATE) {
                    State state = current(session);
                    Job job = checkJob(state, session, selected);
                    if (!claim.cancelled && job.phase() == Phase.PENDING) replace(state, job.phase(Phase.REVIEW));
                }
            } catch (IOException | RuntimeException stopped) {
                // Disconnect/rebind/pause or failed storage must not resurrect old work.
                failure.addSuppressed(stopped);
            }
            throw failure;
        } finally {
            synchronized (GATE) { if (activeWorker == claim) activeWorker = null; }
        }
    }

    /** Existing Drive upload/verification endpoints only. No ACL, share URL, queue transfer or delete. */
    private static boolean privateExchange(Selection selected, String method, URI url,
            Map<String, String> headers, byte[] body) {
        if (url == null || method == null || headers == null || body == null
                || !"https".equals(url.getScheme()) || !"www.googleapis.com".equals(url.getHost())
                || url.getPort() != -1 || url.getRawUserInfo() != null || url.getRawFragment() != null) return false;
        String path = url.getRawPath(), query = url.getRawQuery();
        if ("GET".equals(method) && body.length == 0 && headers.isEmpty()) {
            return ("/drive/v3/about".equals(path) && "fields=user%28permissionId%2CemailAddress%29".equals(query))
                    || ("/drive/v3/files/generateIds".equals(path) && "count=1&space=drive&type=files".equals(query))
                    || (path.matches("/drive/v3/files/[A-Za-z0-9_-]{1,200}")
                        && "fields=id%2Csize%2Csha256Checksum%2CownedByMe%2CmimeType%2Ctrashed".equals(query));
        }
        if (!"/upload/drive/v3/files".equals(path)) return false;
        if ("POST".equals(method)) return "uploadType=resumable&fields=id".equals(query)
                && body.length > 0 && body.length <= 4_096
                && headers.keySet().equals(java.util.Set.of("Content-Type", "X-Upload-Content-Type", "X-Upload-Content-Length"))
                && "application/json; charset=UTF-8".equals(headers.get("Content-Type"))
                && selected.mime().equals(headers.get("X-Upload-Content-Type"))
                && Long.toString(selected.size()).equals(headers.get("X-Upload-Content-Length"))
                && exactCreateBody(selected, body);
        return "PUT".equals(method) && query != null
                && query.matches("(?:[^&]+&)*upload_id=[A-Za-z0-9_.%~-]+(?:&[^&]+)*")
                && body.length <= DriveVideoUpload.CHUNK_BYTES
                && headers.keySet().equals(java.util.Set.of("Content-Type", "Content-Range"))
                && selected.mime().equals(headers.get("Content-Type"))
                && exactRange(selected.size(), headers.get("Content-Range"), body.length);
    }

    private static boolean matches(Reservation receipt, Selection selected, String owner) {
        return receipt != null && receipt.video().equals(selected.video()) && receipt.owner().equals(owner)
                && receipt.digest().equals(selected.digest()) && receipt.size() == selected.size()
                && receipt.mime().equals(selected.mime());
    }

    private static boolean exactCreateBody(Selection selected, byte[] body) {
        return createId(selected, body) != null;
    }
    private static String createId(Selection selected, byte[] body) {
        // Same exact JSON construct as DriveVideoUpload.begin; no parents, ACL,
        // app properties or multipart metadata can cross this private worker gate.
        StringBuilder quote = new StringBuilder("\"");
        for (int i = 0; i < selected.label().length(); i++) {
            char c = selected.label().charAt(i);
            if (c == '"' || c == '\\') quote.append('\\').append(c);
            else if (c < 32) quote.append(String.format(Locale.ROOT, "\\u%04x", (int)c));
            else quote.append(c);
        }
        quote.append('"');
        String prefix = "{\"name\":" + quote + ",\"id\":\"";
        String text = new String(body, StandardCharsets.UTF_8);
        return java.util.Arrays.equals(body, text.getBytes(StandardCharsets.UTF_8))
                && text.length() >= prefix.length() + 3
                && text.startsWith(prefix) && text.endsWith("\"}")
                && text.substring(prefix.length(), text.length() - 2).matches("[A-Za-z0-9_-]{1,200}")
                ? text.substring(prefix.length(), text.length() - 2) : null;
    }

    private static boolean exactRange(long total, String range, int bytes) {
        if (range == null) return false;
        if (bytes == 0) return ("bytes */" + total).equals(range);
        var match = java.util.regex.Pattern.compile("bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})").matcher(range);
        if (!match.matches()) return false;
        try {
            long start = Long.parseLong(match.group(1)), end = Long.parseLong(match.group(2));
            return Long.toString(total).equals(match.group(3)) && start <= end && end < total
                    && end - start + 1 == bytes && (end + 1 == total || bytes % (256 * 1024) == 0);
        } catch (NumberFormatException invalid) { return false; }
    }

    private static void cancelClaim(String video) {
        if (activeWorker != null && (video == null || activeWorker.video.equals(video)))
            activeWorker.cancelled = true;
    }

    private State current(Session session) throws IOException {
        State state = load();
        if (Thread.currentThread().isInterrupted() || session == null || session.origin != this || session.rejected
                || (session.manualTap != null && !session.manualTap.current()) || (session.opportunity!=null && (!session.opportunity.valid()||DISCONNECT_PENDING.get()!=0)) || state.account() == null
                || !state.epoch().equals(session.epoch) || !state.account().equals(session.account))
            throw new IOException("Drive connection changed or stopped");
        return state;
    }

    private static Account identity(String email, DriveVideoUpload.Transport provider) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Drive connection cancelled");
        String owner = DriveVideoUpload.ownerPermissionId(Objects.requireNonNull(provider), email);
        try {
            byte[] raw = MessageDigest.getInstance("SHA-256").digest(owner.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(raw.length * 2);
            for (byte b : raw) hex.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
            String digest = hex.toString();
            return new Account(email, digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IOException("Drive account fingerprint unavailable");
        }
    }

    private static boolean hash(String value) { return value != null && value.matches("[0-9a-f]{64}"); }
    private static boolean validEmail(String email) {
        return email != null && email.length() <= 254 && email.indexOf('@') > 0
                && !email.endsWith("@") && email.chars().noneMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c));
    }
    private static List<Job> pausePending(List<Job> jobs) {
        return jobs.stream().map(j -> j.phase() == Phase.PENDING ? j.phase(Phase.PAUSED) : j).collect(java.util.stream.Collectors.toList());
    }
    private static Job find(State state, String uri) {
        return state.jobs().stream().filter(j -> j.selection().video().equals(uri)).findFirst().orElse(null);
    }
    private static Job matchJob(State state, Session session, Selection selected) throws IOException {
        Job job = find(state, selected.video());
        if (job == null || !job.owner().equals(session.account.owner()) || !job.selection().equals(selected))
            throw new IOException("Drive job does not match the selected account and video");
        return job;
    }
    private static boolean exactTap(Session session, Selection selected, boolean retryRequired) {
        return session.manualTap != null && session.manualTap.current()
                && selected.video().equals(session.manualTap.video)
                && (!retryRequired || session.manualTap.explicitRetry);
    }
    // Selected-origin jobs never inherit generic reconnect authority, even when
    // explicit retry left PENDING or opt-out removed ongoingConsent.
    private static Job checkJob(State state, Session session, Selection selected) throws IOException {
        Job job = matchJob(state, session, selected);
        boolean exactRetry = exactTap(session, selected, true);
        if (session.privateSelection != null) {
            if (!session.privateSelection.equals(selected) || job.ongoingConsent() == null
                    || !(exactRetry || session.opportunity != null && session.opportunity.valid()))
                throw new IOException("Selected private upload consent changed");
        } else if (job.selectedAllocation() != null && !exactRetry) {
            throw new IOException("Exact affirmative selected upload retry required");
        }
        return job;
    }
    // Completed read/link reconnection remains separate from upload authority:
    // the existing explicit share confirmation still governs ACL operations.
    private static Job checkCompletedJob(State state, Session session, Selection selected) throws IOException {
        Job job = matchJob(state, session, selected);
        if (session.privateSelection != null
                || job.selectedAllocation() != null && !exactTap(session, selected, false))
            throw new IOException("Exact selected link reconnection required");
        return job;
    }
    void requireRunAdmission(Session session, Selection selected) throws IOException {
        synchronized (GATE) { checkJob(current(session), session, selected); }
    }
    private void replace(State state, Job replacement) throws IOException {
        List<Job> jobs = new ArrayList<>(state.jobs());
        int pos = jobs.indexOf(find(state, replacement.selection().video()));
        if (pos < 0) throw new IOException("Drive job disappeared");
        jobs.set(pos, replacement);
        save(new State(state.epoch(), state.account(), jobs,state.leases()));
    }

    private State load() throws IOException {
        byte[] bytes = store.read();
        if (bytes == null) {
            State initial = new State(UUID.randomUUID(), null, List.of(),List.of());
            save(initial);
            return initial;
        }
        return decodeState(bytes);
    }

    /** Read-only callers never initialize missing storage. */
    private State loadExisting() throws IOException {
        byte[] bytes = store.read();
        if (bytes == null) throw new IOException("Drive recovery unavailable");
        return decodeState(bytes);
    }

    private static State decodeState(byte[] bytes) throws IOException {
        if (bytes.length < 1 || bytes.length > MAX_STATE_BYTES) throw new IOException("Invalid Drive queue size");
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version=input.readInt();if (version != 2 && version!=3) throw new IOException("Unsupported Drive queue version");
            UUID epoch = new UUID(input.readLong(), input.readLong());
            Account account = input.readBoolean() ? new Account(input.readUTF(), input.readUTF()) : null;
            int count = input.readInt();
            if (count < 0 || count > MAX_JOBS) throw new IOException("Invalid Drive queue count");
            List<Job> jobs = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Selection selection = new Selection(input.readUTF(), input.readUTF(), input.readUTF(),
                        input.readLong(), input.readUTF());
                jobs.add(new Job(selection, input.readUTF(), Phase.valueOf(input.readUTF()),
                        input.readBoolean() ? input.readUTF() : null,
                        input.readBoolean() ? input.readUTF() : null, input.readBoolean(),version==3&&input.readBoolean()?new UUID(input.readLong(),input.readLong()):null,
                        version==3&&input.readBoolean()?new UUID(input.readLong(),input.readLong()):null));
            }
            var leases=new ArrayList<SelectedLease>();
            if(version==3){
                int n=input.readInt();if(n<0||n>MAX_JOBS-count)throw new IOException("Invalid selected lease count");
                for(int i=0;i<n;i++){
                    var selection=new Selection(input.readUTF(),input.readUTF(),input.readUTF(),input.readLong(),input.readUTF());
                    var owner=new Account(input.readUTF(),input.readUTF());
                    var consent=new UUID(input.readLong(),input.readLong());var allocation=new UUID(input.readLong(),input.readLong());
                    leases.add(new SelectedLease(selection,owner,consent,allocation,input.readBoolean()));
                }
            }
            if (input.read() != -1) throw new IOException("Trailing Drive queue data");
            return new State(epoch, account, jobs,leases);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid Drive queue record", invalid);
        }
    }

    private void save(State state) throws IOException {
        STATE_GENERATION.set(new StateGeneration(false));
        try {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(buffer)) {
            output.writeInt(3);
            output.writeLong(state.epoch().getMostSignificantBits());
            output.writeLong(state.epoch().getLeastSignificantBits());
            output.writeBoolean(state.account() != null);
            if (state.account() != null) {
                output.writeUTF(state.account().email());
                output.writeUTF(state.account().owner());
            }
            output.writeInt(state.jobs().size());
            for (Job job : state.jobs()) {
                Selection selected = job.selection();
                output.writeUTF(selected.video());
                output.writeUTF(selected.label());
                output.writeUTF(selected.digest());
                output.writeLong(selected.size());
                output.writeUTF(selected.mime());
                output.writeUTF(job.owner());
                output.writeUTF(job.phase().name());
                output.writeBoolean(job.fileId() != null);
                if (job.fileId() != null) output.writeUTF(job.fileId());
                output.writeBoolean(job.reservedId() != null);
                if (job.reservedId() != null) output.writeUTF(job.reservedId());
                output.writeBoolean(job.createAttempted());
                output.writeBoolean(job.ongoingConsent()!=null);
                if(job.ongoingConsent()!=null){output.writeLong(job.ongoingConsent().getMostSignificantBits());output.writeLong(job.ongoingConsent().getLeastSignificantBits());}
                output.writeBoolean(job.selectedAllocation()!=null);
                if(job.selectedAllocation()!=null){output.writeLong(job.selectedAllocation().getMostSignificantBits());output.writeLong(job.selectedAllocation().getLeastSignificantBits());}
            }
            output.writeInt(state.leases().size());
            for(var lease:state.leases()){
                var selected=lease.selection();output.writeUTF(selected.video());output.writeUTF(selected.label());output.writeUTF(selected.digest());
                output.writeLong(selected.size());output.writeUTF(selected.mime());output.writeUTF(lease.account().email());output.writeUTF(lease.account().owner());
                output.writeLong(lease.consent().getMostSignificantBits());output.writeLong(lease.consent().getLeastSignificantBits());
                output.writeLong(lease.allocation().getMostSignificantBits());output.writeLong(lease.allocation().getLeastSignificantBits());
                output.writeBoolean(lease.active());
            }
        }
        byte[] bytes = buffer.toByteArray();
        if (bytes.length > MAX_STATE_BYTES) throw new IOException("Drive queue capacity exceeded");
        store.write(bytes);
        byte[] confirmed = store.read();
        if (confirmed == null || !MessageDigest.isEqual(bytes, confirmed)) throw new IOException("Drive queue write not confirmed");
        } finally {
            STATE_GENERATION.set(new StateGeneration(true));
        }
    }
}
