package com.alroy.beatdrop;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Explicit foreground one-use capability for the official Preview's own APK. */
final class RootUpdateSession {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long CHECK_MS = 20_000, IDLE_MS = 120_000, ACQUIRE_MS = 120_000,             INSTALL_MS = 180_000;
    private static final String PREFS = "root_preview_install_pending";
    private static final String READY = "BEATDROP_PREVIEW_READY", REJECTED = "BEATDROP_PREVIEW_PREWRITE_REJECTED",
            INSTALL_FAILED = "BEATDROP_PREVIEW_INSTALL_FAILED";
    // Fixed supervisor, not an interactive shell. Input is three strict scalars and
    // exactly the APK bytes. No path, executable, argument, or package from the caller.
    private static final String SUPERVISOR = """
            /system/bin/id || exit 1
            [ "$(/system/bin/id -u)" = 0 ] || exit 1
            [ "$(/system/bin/am get-current-user)" = 0 ] || exit 1
            echo BEATDROP_PREVIEW_READY
            reject() { echo BEATDROP_PREVIEW_PREWRITE_REJECTED; exit 42; }
            IFS= read -r size || reject
            IFS= read -r sha || reject
            IFS= read -r version || reject
            case "$size" in ''|*[!0-9]*) reject;; esac
            case "$sha" in ''|*[!0-9a-f]*) reject;; esac
            case "$version" in ''|*[!0-9]*) reject;; esac
            [ "${#size}" -le 9 ] && [ "$size" -gt 0 ] && [ "$size" -le 134217728 ] || reject
            [ "${#sha}" -eq 64 ] && [ "${#version}" -le 10 ] && [ "$version" -le 2147483647 ] || reject
            umask 077
            stage=$(/system/bin/toybox mktemp -d /data/local/tmp/beatdrop-preview.XXXXXXXX) || reject
            apk="$stage/verified.apk"
            cleanup() { /system/bin/toybox rm -f "$apk"; /system/bin/toybox rmdir "$stage"; }
            trap cleanup EXIT
            trap 'exit 1' HUP INT TERM
            /system/bin/toybox head -c "$size" > "$apk" || reject
            actual=$(/system/bin/toybox wc -c < "$apk") || reject
            [ "$actual" -eq "$size" ] || reject
            actual=$(/system/bin/toybox sha256sum "$apk") || reject
            [ "${actual%% *}" = "$sha" ] || reject
            [ "$(/system/bin/id -u)" = 0 ] && [ "$(/system/bin/am get-current-user)" = 0 ] || reject
            installed=$(/system/bin/pm list packages --show-versioncode --user 0 com.alroy.beatdrop.preview) || reject
            case "$installed" in 'package:com.alroy.beatdrop.preview versionCode:'*) old=${installed#*versionCode:};; *) reject;; esac
            case "$old" in ''|*[!0-9]*) reject;; esac
            [ "${#old}" -le 10 ] && [ "$old" -lt "$version" ] || reject
            # Atomic package-manager verification; no downgrade, no arbitrary package.
            if /system/bin/pm install -r --user 0 "$apk" >/dev/null 2>&1; then
                exit 0
            fi
            echo BEATDROP_PREVIEW_INSTALL_FAILED
            exit 43
            """;

    enum Start { SYSTEM, STARTED, BLOCKED }
    enum Terminal { UNKNOWN, PREWRITE_REJECTED, INSTALL_FAILED }
    enum Disposition { NONE, PENDING, VERIFIED, SUPERSEDED, FAILED }
    private static Grant live;

    private RootUpdateSession() {}

    /** Invoked only by explicit Check Root or a verified, explicitly chosen foreground install. */
    static Grant prepare(Context context) {
        if (live != null) live.close();
        live = null;
        if (!(context instanceof Activity activity) || !(activity instanceof LifecycleOwner owner)
                || !PreviewUpdateContract.PACKAGE.equals(activity.getPackageName())
                || !PreviewUpdateContract.ownerUserUid(android.os.Process.myUid())
                || !owner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) return null;
        Grant created = new Grant(activity, owner);
        live = created;
        owner.getLifecycle().addObserver(created);
        MAIN.postDelayed(created.expire, ACQUIRE_MS);
        return created;
    }

    private static SharedPreferences prefs(Activity activity) {
        return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Durable prior attempt, never a grant. No expensive hashing in UI render. */
    static boolean pending(Activity activity) { return prefs(activity).getLong("target", 0) > 0; }

    private static Disposition lastDisposition(SharedPreferences p) {
        try { return Disposition.valueOf(p.getString("lastDisposition", Disposition.NONE.name())); }
        catch (IllegalArgumentException unknown) { return Disposition.NONE; }
    }

    private static String text(Map<String,?> data, String key, String fallback) {
        Object value = data.get(key);
        return value instanceof String s ? s : fallback;
    }
    private static long number(Map<String,?> data, String key, long fallback) {
        Object value = data.get(key);
        return value instanceof Number n ? n.longValue() : fallback;
    }

    /** Run only on opening the updater, explicit local check, or terminal supervisor return. */
    static void reconcile(Activity activity, Terminal terminal, Consumer<Disposition> callback) {
        if (Looper.myLooper() != MAIN.getLooper()) {
            MAIN.post(() -> callback.accept(Disposition.PENDING));
            return;
        }
        SharedPreferences p = prefs(activity);
        long target = p.getLong("target", 0);
        if (target == 0) { callback.accept(lastDisposition(p)); return; }
        if (terminal != Terminal.UNKNOWN) p.edit().putString("terminal", terminal.name()).commit();
        // Freeze the exact attempt on Main, including its distinct local nonce.
        // The worker reads the APK only; all pending mutations serialize on Main.
        Map<String,?> snapshot = new HashMap<>(p.getAll());
        String expected = text(snapshot, "digest", "");
        new Thread(() -> {
            PreviewUpdateContract.RootReadback proof = PreviewUpdateContract.RootReadback.PENDING;
            PreviewUpdates.InstalledIdentity attested = null;
            try {
                PreviewUpdates.InstalledIdentity current = PreviewUpdates.installedIdentity(activity, true);
                attested = current;
                boolean official = PreviewUpdateContract.PACKAGE.equals(text(snapshot, "package", ""))
                        && PreviewUpdateContract.CERT.equals(text(snapshot, "cert", ""))
                        && PreviewUpdateContract.rootInstallScalars(1, expected, target);
                boolean retained = current.uid == number(snapshot, "oldUid", -1)
                        && current.firstInstallTime == number(snapshot, "oldTime", -1);
                boolean exactTarget = current.version == target && current.versionName.equals(text(snapshot, "targetName", ""))
                        && current.sha256.equals(expected);
                boolean exactOld = current.version == number(snapshot, "oldVersion", -1)
                        && current.versionName.equals(text(snapshot, "oldName", ""))
                        && current.sha256.equals(text(snapshot, "oldDigest", ""));
                String observedTerminal = text(snapshot, "terminal", Terminal.UNKNOWN.name());
                boolean failed = terminal != Terminal.UNKNOWN || Terminal.PREWRITE_REJECTED.name().equals(observedTerminal)
                        || Terminal.INSTALL_FAILED.name().equals(observedTerminal);
                proof = PreviewUpdateContract.rootReadback(official, retained,
                        current.version, target, exactTarget, exactOld, failed);
            } catch (Exception unavailable) { /* preserve uncertain attempt */ }
            PreviewUpdateContract.RootReadback observed = proof;
            PreviewUpdates.InstalledIdentity identity = attested;
            MAIN.post(() -> {
                Disposition result = Disposition.PENDING;
                // This compare and commit share Main with start() and every
                // pending mutation. Old readback cannot clear any newer nonce.
                if (observed != PreviewUpdateContract.RootReadback.PENDING
                        && PreviewUpdateContract.sameRootAttempt(snapshot, p.getAll())
                        && stillInstalled(activity, identity)
                        && p.edit().clear().putString("lastDisposition", observed.name()).commit())
                    result = Disposition.valueOf(observed.name());
                if (result == Disposition.PENDING && p.getLong("target", 0) == 0) result = lastDisposition(p);
                callback.accept(result);
            });
        }, "preview-root-installed-readback").start();
    }

    private static boolean stillInstalled(Activity activity, PreviewUpdates.InstalledIdentity identity) {
        try { return identity != null && identity.sameMetadata(PreviewUpdates.installedIdentity(activity, false)); }
        catch (Exception unavailable) { return false; }
    }

    static boolean available(Activity activity) {
        Grant grant = live;
        return grant != null && grant.activity == activity && grant.usable();
    }

    /**
     * Existing tier history and passive provider signs are hints only. The Store
     * flavor has an inert TierDetector stub and must never inspect Root providers.
     */
    static boolean installRootHint(Activity activity) {
        if (BuildConfig.STORE || !PreviewUpdateContract.ownerUserUid(android.os.Process.myUid()))
            return false;
        CapabilityTier.RootState state = TierDetector.rootState(activity);
        return PreviewUpdateContract.rootInstallHint(available(activity),
                state == CapabilityTier.RootState.GRANTED, state == CapabilityTier.RootState.DENIED,
                state == CapabilityTier.RootState.PRESENT);
    }

    /**
     * Called after the single foreground Download & Install tap AND APK verification.
     * The manager decides real current permission; a manager-owned prompt must never be
     * bypassed. Only the fixed existing supervisor may run, once. No APK bytes or
     * durable installation claim are submitted until start() accepts the exact grant.
     */
    static Grant acquireForInstall(Activity activity, PreviewUpdates.VerifiedUpdate update,
            Consumer<Grant> callback) {
        if (Looper.myLooper() != MAIN.getLooper()) throw new IllegalStateException("Main thread required");
        if (BuildConfig.STORE || update == null || pending(activity) || !(activity instanceof LifecycleOwner owner)
                || !owner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                || !PreviewUpdateContract.rootInstallScalars(update.size, update.digest, update.version)
                || !update.file.isFile() || update.file.length() != update.size) {
            MAIN.post(() -> callback.accept(null));
            return null;
        }
        Grant existing = live;
        if (existing != null && existing.activity == activity && existing.usable()) {
            MAIN.post(() -> callback.accept(existing));
            return existing;
        }
        Grant fresh = prepare(activity);
        if (fresh == null) {
            MAIN.post(() -> callback.accept(null));
            return null;
        }
        AtomicBoolean delivered = new AtomicBoolean();
        Runnable timeout = () -> {
            if (delivered.compareAndSet(false, true)) {
                fresh.close();
                callback.accept(null);
            }
        };
        MAIN.postDelayed(timeout, ACQUIRE_MS);
        new Thread(() -> {
            if (!fresh.closed.get()) fresh.open(); // The root-manager prompt covers us; cancel/destroy closes.
            MAIN.post(() -> {
                if (!delivered.compareAndSet(false, true)) return;
                MAIN.removeCallbacks(timeout);
                if (live == fresh && !fresh.closed.get()) callback.accept(fresh);
                else {
                    fresh.close();
                    callback.accept(null);
                }
            });
        }, "preview-root-install-authorize").start();
        return fresh;
    }

    /** Call only from the single explicit install action after the private verified token is made. */
    static Start start(Activity activity, PreviewUpdates.VerifiedUpdate update, Grant expected,
            Consumer<Disposition> callback) {
        if (Looper.myLooper() != MAIN.getLooper()) return Start.BLOCKED;
        if (pending(activity)) return Start.BLOCKED;
        Grant grant = live;
        if (grant == null || grant != expected || grant.activity != activity || !grant.usable())
            return Start.SYSTEM;
        if (!PreviewUpdateContract.rootInstallScalars(update.size, update.digest, update.version)
                || !update.file.isFile() || update.file.length() != update.size) return Start.BLOCKED;
        try {
            PreviewUpdates.InstalledIdentity current = PreviewUpdates.installedIdentity(activity, false);
            if (!update.before.sameMetadata(current) || current.version >= update.version) return Start.BLOCKED;
        } catch (Exception unavailable) { return Start.BLOCKED; }
        SharedPreferences p = prefs(activity);
        String attempt = UUID.randomUUID().toString();
        if (!p.edit().clear().putString("attempt", attempt).putLong("target", update.version).putString("targetName", update.versionName)
                .putString("digest", update.digest).putString("package", PreviewUpdateContract.PACKAGE)
                .putString("cert", PreviewUpdateContract.CERT).putLong("oldVersion", update.before.version)
                .putString("oldName", update.before.versionName).putString("oldDigest", update.before.sha256)
                .putInt("oldUid", update.before.uid).putLong("oldTime", update.before.firstInstallTime).commit()) {
            grant.close();
            return Start.BLOCKED;
        }
        live = null; // Never reuse a capability, even if a write is uncertain.
        grant.consumed = true;
        MAIN.removeCallbacks(grant.expire);
        MAIN.postDelayed(grant.expire, INSTALL_MS);
        new Thread(() -> {
            Terminal terminal = grant.send(update);
            update.file.delete();
            grant.close();
            MAIN.post(() -> {
                if (attempt.equals(p.getString("attempt", "")) && p.getLong("target", 0) == update.version
                        && update.digest.equals(p.getString("digest", "")))
                    reconcile(activity, terminal, callback);
            });
        }, "preview-root-one-install").start();
        return Start.STARTED;
    }

    static final class Grant implements DefaultLifecycleObserver {
        final Activity activity;
        final LifecycleOwner owner;
        final AtomicBoolean closed = new AtomicBoolean();
        final Runnable expire = this::close;
        volatile Process process;
        volatile BufferedReader reader;
        volatile long readyUntil;
        volatile boolean consumed;

        private Grant(Activity activity, LifecycleOwner owner) { this.activity = activity; this.owner = owner; }

        /** Exactly one fixed supervisor invocation from an explicit foreground action. */
        String open() {
            if (closed.get()) return null;
            try {
                Process p = new ProcessBuilder("su", "-c", SUPERVISOR).redirectErrorStream(true).start();
                process = p;
                if (closed.get()) { p.destroyForcibly(); return null; }
                reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String id = line(reader);
                if (!PreviewUpdateContract.isRootId(id)) { close(); return null; }
                if (!READY.equals(line(reader)) || closed.get() || !p.isAlive()) { close(); return id; }
                readyUntil = SystemClock.elapsedRealtime() + IDLE_MS;
                MAIN.post(() -> {
                    if (closed.get()) return;
                    MAIN.removeCallbacks(expire);
                    MAIN.postDelayed(expire, IDLE_MS);
                });
                return id;
            } catch (Exception unavailable) { close(); return null; }
        }

        boolean usable() {
            Process p = process;
            return PreviewUpdateContract.usableRootGrant(!closed.get() && p != null && p.isAlive(),
                    !activity.isDestroyed() && owner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED),
                    consumed, SystemClock.elapsedRealtime(), readyUntil);
        }

        private Terminal send(PreviewUpdates.VerifiedUpdate update) {
            Process p = process;
            if (closed.get() || p == null || !p.isAlive() || !consumed) return Terminal.UNKNOWN;
            try (FileInputStream input = new FileInputStream(update.file)) {
                OutputStream pipe = p.getOutputStream();
                pipe.write((update.size + "\n" + update.digest + "\n" + update.version + "\n").getBytes(StandardCharsets.US_ASCII));
                byte[] bytes = new byte[65536];
                long remaining = update.size;
                while (remaining > 0) {
                    if (closed.get()) return Terminal.UNKNOWN;
                    int count = input.read(bytes, 0, (int)Math.min(bytes.length, remaining));
                    if (count <= 0) return Terminal.UNKNOWN;
                    pipe.write(bytes, 0, count);
                    remaining -= count;
                }
                pipe.close();
                String result = line(reader);
                if (!p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) return Terminal.UNKNOWN;
                if (REJECTED.equals(result) && p.exitValue() == 42) return Terminal.PREWRITE_REJECTED;
                if (INSTALL_FAILED.equals(result) && p.exitValue() == 43) return Terminal.INSTALL_FAILED;
                return Terminal.UNKNOWN;
            } catch (Exception unavailable) { return Terminal.UNKNOWN; }
        }

        /* The root-manager approval prompt covers this activity and stops it;
           that single approval press must not kill the grant it approves.
           Destroy/expiry still close it. */
        @Override public void onStop(LifecycleOwner ignored) { }
        @Override public void onDestroy(LifecycleOwner ignored) { close(); }

        void close() {
            if (!closed.compareAndSet(false, true)) return;
            MAIN.post(() -> {
                MAIN.removeCallbacks(expire);
                owner.getLifecycle().removeObserver(this);
                if (live == this) live = null;
            });
            Process p = process;
            if (p != null) new Thread(() -> { p.destroy(); try {
                if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
            } catch (InterruptedException ignored) { p.destroyForcibly(); Thread.currentThread().interrupt(); }
            }, "preview-root-capability-close").start();
        }
    }

    private static String line(BufferedReader reader) throws java.io.IOException {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < 512; i++) {
            int ch = reader.read();
            if (ch == -1) return null;
            if (ch == '\n') return value.toString();
            if (ch < 32 || ch > 126) throw new java.io.IOException("Invalid supervisor reply");
            value.append((char)ch);
        }
        throw new java.io.IOException("Supervisor reply too long");
    }
}
