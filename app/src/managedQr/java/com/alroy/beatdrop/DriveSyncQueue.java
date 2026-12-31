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

    record Job(Selection selection, String owner, Phase phase, String fileId, String reservedId, boolean createAttempted) {
        Job {
            Objects.requireNonNull(selection);
            Objects.requireNonNull(phase);
            if (!hash(owner) || (phase == Phase.UPLOADED) != (fileId != null)
                    || (reservedId != null && !reservedId.matches("[A-Za-z0-9_-]{1,200}"))
                    || (createAttempted && reservedId == null) || (fileId != null && !fileId.equals(reservedId)))
                throw new IllegalArgumentException("Invalid Drive queue job");
        }
        Job phase(Phase next) { return new Job(selection, owner, next, null, reservedId, createAttempted); }
        Job reserve(String id, boolean attempted) {
            return new Job(selection, owner, phase, fileId, id, attempted);
        }
        @Override public String toString() { return "Drive queue job (" + phase + ")"; }
    }

    record Account(String email, String owner) {
        Account {
            if (!validEmail(email) || !hash(owner)) throw new IllegalArgumentException("Invalid Drive account");
            email = email.toLowerCase(Locale.ROOT);
        }
        @Override public String toString() { return "Remembered Drive account"; }
    }

    private record State(UUID epoch, Account account, List<Job> jobs) {
        State {
            Objects.requireNonNull(epoch);
            jobs = List.copyOf(jobs);
            if (jobs.size() > MAX_JOBS) throw new IllegalArgumentException("Drive queue capacity");
            var seen = new java.util.HashSet<String>();
            for (Job job : jobs) {
                if (!seen.add(job.selection().video()) || (job.phase() == Phase.PENDING
                        && (account == null || !account.owner().equals(job.owner()))))
                    throw new IllegalArgumentException("Invalid Drive queue ownership");
            }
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
            Job job = find(state, tap.video);
            if (job == null) return new ManualAttempt(tap, null, null, null);
            Account account = state.account();
            if (account == null || !account.owner().equals(job.owner()))
                throw new IOException("Reconnect original Drive account before retry");
            if (!tap.explicitRetry && job.phase() != Phase.UPLOADED)
                throw new IOException("Link reconnect cannot resume private upload");
            State captured = new State(UUID.randomUUID(), account, state.jobs());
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

    /** User disconnect of this admitted account is durable, even when an
     * unrelated Activity held a pending manual authorization callback. */
    void disconnectOwned(String video) throws IOException {
        synchronized (GATE) {
            Job job = lookupOwned(video);
            if (job == null) return;
            State state = load();
            if (state.account() == null || !job.owner().equals(state.account().owner())) return;
            save(new State(UUID.randomUUID(), null, pausePending(state.jobs())));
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
        private Session(UUID epoch, Account account, DriveVideoUpload.Transport provider) {
            this(epoch, account, provider, null);
        }
        private Session(UUID epoch, Account account, DriveVideoUpload.Transport provider, TapIntent manualTap) {
            this.epoch = epoch;
            this.account = account;
            this.provider = provider;
            this.manualTap = manualTap;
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
            State next = new State(UUID.randomUUID(), previous.account(), previous.jobs());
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
            State next = new State(UUID.randomUUID(), verified, pausePending(before.jobs()));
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
            save(new State(UUID.randomUUID(), null, pausePending(state.jobs())));
            cancelClaim(null);
        }
    }

    /** Queue only the explicitly selected, immutable staged source; never enumerate media. */
    Job admit(Session session, Selection selected) throws IOException {
        synchronized (DriveSyncOwnership.LOCK) {
          synchronized (GATE) {
            State state = current(session);
            Job existing = find(state, selected.video());
            if (existing != null) {
                // Journal identity is keyed by URI. A changed source or owner is not new work.
                if (!existing.owner().equals(session.account.owner()) || !existing.selection().equals(selected))
                    throw new IOException("Drive recovery belongs to a different selection");
                return existing;
            }
            if (state.jobs().size() >= MAX_JOBS) throw new IOException("Drive queue is full");
            Job queued = new Job(selected, session.account.owner(), Phase.PENDING, null, null, false);
            List<Job> jobs = new ArrayList<>(state.jobs());
            jobs.add(queued);
            save(new State(state.epoch(), state.account(), jobs));
            return queued;
          }
        }
    }

    /** Internal ownership routing only. Never use to disclose other-account state. */
    Job lookupOwned(String video) throws IOException {
        synchronized (GATE) {
            if (!VideoAttachment.isLocalVideo(video)) throw new IOException("Invalid selected Drive video");
            if (store.read() == null) return null; // no state creation during legacy routing
            return find(load(), video);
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
            State state = current(session);
            Job job = checkJob(state, session, selected);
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
        Job job = checkJob(current(session), session, selected);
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
            State state = current(session);
            Job job = checkJob(state, session, selected);
            if (job.phase() == Phase.PENDING || job.phase() == Phase.UPLOADED) return;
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
                Job result = new Job(selected, job.owner(), Phase.UPLOADED, receipt.id(), receipt.id(), true);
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
                || (session.manualTap != null && !session.manualTap.current()) || state.account() == null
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
    private static Job checkJob(State state, Session session, Selection selected) throws IOException {
        Job job = find(state, selected.video());
        if (job == null || !job.owner().equals(session.account.owner()) || !job.selection().equals(selected))
            throw new IOException("Drive job does not match the selected account and video");
        return job;
    }
    private void replace(State state, Job replacement) throws IOException {
        List<Job> jobs = new ArrayList<>(state.jobs());
        int pos = jobs.indexOf(find(state, replacement.selection().video()));
        if (pos < 0) throw new IOException("Drive job disappeared");
        jobs.set(pos, replacement);
        save(new State(state.epoch(), state.account(), jobs));
    }

    private State load() throws IOException {
        byte[] bytes = store.read();
        if (bytes == null) {
            State initial = new State(UUID.randomUUID(), null, List.of());
            save(initial);
            return initial;
        }
        if (bytes.length < 1 || bytes.length > MAX_STATE_BYTES) throw new IOException("Invalid Drive queue size");
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (input.readInt() != 2) throw new IOException("Unsupported Drive queue version");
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
                        input.readBoolean() ? input.readUTF() : null, input.readBoolean()));
            }
            if (input.read() != -1) throw new IOException("Trailing Drive queue data");
            return new State(epoch, account, jobs);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid Drive queue record", invalid);
        }
    }

    private void save(State state) throws IOException {
        STATE_GENERATION.set(new StateGeneration(false));
        try {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(buffer)) {
            output.writeInt(2);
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
