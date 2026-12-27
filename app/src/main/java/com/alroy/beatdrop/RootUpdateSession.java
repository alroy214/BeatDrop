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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Explicit-check-only, foreground one-use capability for the official Preview's own APK. */
final class RootUpdateSession {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long CHECK_MS = 20_000, IDLE_MS = 120_000, INSTALL_MS = 90_000;
    private static final String PREFS = "root_preview_install_pending";
    private static final String READY = "BEATDROP_PREVIEW_READY", REJECTED = "BEATDROP_PREVIEW_PREWRITE_REJECTED";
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
            /system/bin/pm install -r --user 0 --pkg com.alroy.beatdrop.preview -S "$size" - < "$apk" >/dev/null 2>&1
            exit $?
            """;

    enum Start { SYSTEM, STARTED, BLOCKED }
    private static Grant live;

    private RootUpdateSession() {}

    /** Invoked only by the already explicit Check Root action, never by an update. */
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
        MAIN.postDelayed(created.expire, CHECK_MS);
        return created;
    }

    private static SharedPreferences prefs(Activity activity) {
        return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** A stored install attempt is not authorization. Clear only by official version readback. */
    static boolean pending(Activity activity) {
        SharedPreferences p = prefs(activity);
        long target = p.getLong("target", 0);
        if (target == 0) return false;
        try {
            if (PreviewUpdates.installedVersion(activity) >= target)
                return !p.edit().clear().commit();
        } catch (Exception unavailable) { /* uncertain, never clear */ }
        return true;
    }

    static boolean available(Activity activity) {
        Grant grant = live;
        return grant != null && grant.activity == activity && grant.usable();
    }

    /** Call only from the single explicit install action after the private verified token is made. */
    static Start start(Activity activity, PreviewUpdates.VerifiedUpdate update, Consumer<Boolean> prewriteRejected) {
        if (pending(activity)) return Start.BLOCKED;
        Grant grant = live;
        if (grant == null || grant.activity != activity || !grant.usable()) return Start.SYSTEM;
        if (!PreviewUpdateContract.rootInstallScalars(update.size, update.digest, update.version)
                || !update.file.isFile() || update.file.length() != update.size) return Start.BLOCKED;
        try {
            if (PreviewUpdates.installedVersion(activity) >= update.version) return Start.BLOCKED;
        } catch (Exception unavailable) { return Start.BLOCKED; }
        SharedPreferences p = prefs(activity);
        if (!p.edit().putLong("target", update.version).putString("digest", update.digest).commit()) {
            grant.close();
            return Start.BLOCKED;
        }
        live = null; // Never reuse a capability, even if a write is uncertain.
        grant.consumed = true;
        MAIN.removeCallbacks(grant.expire);
        MAIN.postDelayed(grant.expire, INSTALL_MS);
        new Thread(() -> {
            boolean rejected = grant.send(update);
            update.file.delete();
            grant.close();
            MAIN.post(() -> {
                // The only terminal non-install result is an exact supervisor
                // marker with exit 42, before the PM command was ever invoked.
                boolean cleared = rejected && p.getLong("target", 0) == update.version
                        && update.digest.equals(p.getString("digest", "")) && p.edit().clear().commit();
                prewriteRejected.accept(cleared);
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

        /** Exactly one su invocation from the explicit existing root check. */
        String open() {
            if (closed.get()) return null;
            try {
                Process p = new ProcessBuilder("su", "-c", SUPERVISOR).redirectErrorStream(true).start();
                process = p;
                if (closed.get()) { p.destroyForcibly(); return null; }
                reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String id = line(reader);
                if (!CapabilityTier.isRootId(id)) { close(); return null; }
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

        private boolean send(PreviewUpdates.VerifiedUpdate update) {
            Process p = process;
            if (closed.get() || p == null || !p.isAlive() || !consumed) return false;
            try (FileInputStream input = new FileInputStream(update.file)) {
                OutputStream pipe = p.getOutputStream();
                pipe.write((update.size + "\n" + update.digest + "\n" + update.version + "\n").getBytes(StandardCharsets.US_ASCII));
                byte[] bytes = new byte[65536];
                long remaining = update.size;
                while (remaining > 0) {
                    if (closed.get()) return false;
                    int count = input.read(bytes, 0, (int)Math.min(bytes.length, remaining));
                    if (count <= 0) return false;
                    pipe.write(bytes, 0, count);
                    remaining -= count;
                }
                pipe.close();
                String result = line(reader);
                return REJECTED.equals(result) && p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 42;
            } catch (Exception unavailable) { return false; }
        }

        @Override public void onStop(LifecycleOwner ignored) { close(); }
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
