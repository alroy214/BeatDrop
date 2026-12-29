package com.alroy.beatdrop;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

final class PreviewUpdates {
    private static final String FEED = "https://api.github.com/repos/alroy214/BeatDrop/releases?per_page=100";
    private static final int TIMEOUT = 15000;
    private final Activity activity;
    private final LinearLayout card;
    private final TextView status;
    private final MaterialButton check, install, cancel;
    private final LinearProgressIndicator progress;
    private Candidate candidate;
    private boolean passiveCandidate;
    private final PassiveOffer offer;
    private Operation current;
    private boolean rootReadbackBusy;
    private int installResumeWaits;

    static boolean autoCheckEnabled(Activity activity) {
        return activity.getSharedPreferences("foreground_update_offer", Activity.MODE_PRIVATE)
                .getBoolean("enabled", false);
    }

    private PreviewUpdates(Activity activity, LinearLayout card) {
        this.activity = activity;
        this.card = card;
        offer = passive(activity);
        // Passive checks are opt-in; explicit Check and Install remain separate.
        LinearLayout autoRow = new LinearLayout(activity);
        autoRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView autoLabel = new TextView(activity);
        autoLabel.setText(R.string.foreground_update_offer_enabled);
        MaterialUi.rowTitle(autoLabel);
        autoRow.addView(autoLabel, new LinearLayout.LayoutParams(0, -2, 1));
        com.google.android.material.materialswitch.MaterialSwitch autoSwitch =
                new com.google.android.material.materialswitch.MaterialSwitch(activity);
        autoSwitch.setChecked(offer.enabled());
        BinarySwitchStyle.apply(autoSwitch);
        autoSwitch.setContentDescription(
                activity.getString(R.string.foreground_update_offer_enabled));
        autoSwitch.setOnCheckedChangeListener((v, checked) -> {
            offer.setEnabled(checked);
        });
        autoRow.addView(autoSwitch);
        card.addView(autoRow, MaterialUi.spaced(activity, 4));
        status = new TextView(activity);
        MaterialUi.caption(status);
        card.addView(status, MaterialUi.spaced(activity, 4));
        progress = new LinearProgressIndicator(activity);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        card.addView(progress, MaterialUi.spaced(activity, 12));
        check = button(R.string.preview_update_check);
        install = button(R.string.preview_update_download_install);
        cancel = button(android.R.string.cancel);
        check.setOnClickListener(v -> check());
        install.setOnClickListener(v -> install());
        cancel.setOnClickListener(v -> {
            if (current != null) {
                current.cancel();
                cancel.setEnabled(false);
                status.setText(R.string.preview_update_canceling);
            }
        });
        try {
            status.setText(activity.getString(R.string.preview_update_ready,
                    activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName));
        } catch (PackageManager.NameNotFoundException failure) {
            status.setText(R.string.preview_updates);
        }
        renderIdle();
        if (RootUpdateSession.pending(activity)) checkInstalledVersion();
        // Opening Settings is passive; offer metadata may arrive only through the opt-in watcher.
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) { offer.bind(PreviewUpdates.this); }
            public void onViewDetachedFromWindow(View view) {
                offer.unbind(PreviewUpdates.this);
                if (current != null) {
                    current.cancel();
                    status.setText(R.string.preview_update_canceled);
                }
                current = null;
                renderIdle();
            }
        });
        if (card.isAttachedToWindow()) offer.bind(this);
    }

    /** Same Check button, local read-only recovery while an installation is uncertain. */
    private void checkInstalledVersion() { checkInstalledVersion(false); }

    private void checkInstalledVersion(boolean explicitCheck) {
        if (rootReadbackBusy || !RootUpdateSession.pending(activity)) return;
        rootReadbackBusy = true;
        renderIdle();
        RootUpdateSession.reconcile(activity, RootUpdateSession.Terminal.UNKNOWN, result -> {
            rootReadbackBusy = false;
            showRootDisposition(result);
            if (!activity.isDestroyed()) renderIdle();
            if (PreviewUpdateContract.continueAfterFailedRootReadback(explicitCheck,
                    result == RootUpdateSession.Disposition.FAILED, RootUpdateSession.pending(activity))
                    && card.isAttachedToWindow() && !activity.isDestroyed()) check();
        });
    }

    private void showRootDisposition(RootUpdateSession.Disposition result) {
        if (activity.isDestroyed() || !card.isAttachedToWindow() || current != null) return;
        switch (result) {
            case VERIFIED, SUPERSEDED -> { candidate = null; status.setText(R.string.preview_update_current); }
            case FAILED -> status.setText(R.string.preview_update_previous_install_failed);
            case PENDING -> status.setText(R.string.preview_root_install_pending);
            default -> { return; }
        }
        renderIdle();
    }

    private void showPassive(Candidate found) {
        if (current != null || !card.isAttachedToWindow()) return;
        candidate = found;
        passiveCandidate = true;
        status.setText(activity.getString(R.string.preview_update_found, found.run));
        renderIdle();
    }
    private void clearPassive() {
        if (current != null || !passiveCandidate) return;
        passiveCandidate = false;
        candidate = null;
        status.setText(R.string.preview_updates);
        renderIdle();
    }

    private static final java.util.Map<Activity, PassiveOffer> PASSIVE = new java.util.WeakHashMap<>();
    private static final java.util.concurrent.locks.ReentrantLock DISCOVERY =
            new java.util.concurrent.locks.ReentrantLock();

    static void maybeAutoUpdate(Activity activity) {
        if (available(activity)) passive(activity);
    }
    private static PassiveOffer passive(Activity activity) {
        PassiveOffer existing = PASSIVE.get(activity);
        if (existing != null) return existing;
        PassiveOffer created = new PassiveOffer(activity);
        PASSIVE.put(activity, created);
        if (activity instanceof androidx.lifecycle.LifecycleOwner) {
            androidx.lifecycle.LifecycleOwner owner = (androidx.lifecycle.LifecycleOwner) activity;
            owner.getLifecycle().addObserver(created);
        }
        return created;
    }

    /** One opt-in foreground watcher; never handles APK download or installation. */
    private static final class PassiveOffer implements androidx.lifecycle.DefaultLifecycleObserver {
        private static final String CHANNEL = "system_updates";
        private static final int NOTIFICATION = 271150;
        private final Activity activity;
        private final android.content.SharedPreferences prefs;
        private final android.net.ConnectivityManager network;
        private final android.app.NotificationManager notifications;
        private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable observe = this::observe;
        private volatile boolean foreground;
        private volatile int generation;
        private boolean registered, ready, pending;
        private Operation active;
        private Candidate offered;
        private java.lang.ref.WeakReference<PreviewUpdates> card = new java.lang.ref.WeakReference<>(null);
        private final android.net.ConnectivityManager.NetworkCallback callback =
                new android.net.ConnectivityManager.NetworkCallback() {
                    @Override public void onLost(android.net.Network ignored) { schedule(); }
                    @Override public void onCapabilitiesChanged(android.net.Network ignored,
                            android.net.NetworkCapabilities caps) { schedule(); }
                };
        PassiveOffer(Activity activity) {
            this.activity = activity;
            prefs = activity.getSharedPreferences("foreground_update_offer", Activity.MODE_PRIVATE);
            network = activity.getSystemService(android.net.ConnectivityManager.class);
            notifications = activity.getSystemService(android.app.NotificationManager.class);
            if (notifications != null && Build.VERSION.SDK_INT >= 26) {
                notifications.createNotificationChannel(new android.app.NotificationChannel(CHANNEL,
                        activity.getString(R.string.foreground_update_offer_channel),
                        android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
        }
        boolean enabled() { return prefs.getBoolean("enabled", false); }
        void bind(PreviewUpdates current) {
            card = new java.lang.ref.WeakReference<>(current);
            if (offered != null && eligible(generation)) current.showPassive(offered);
        }
        void unbind(PreviewUpdates current) {
            if (card.get() == current) card.clear();
        }
        void setEnabled(boolean enabled) {
            prefs.edit().putBoolean("enabled", enabled).apply();
            invalidate();
            if (!enabled) {
                offered = null;
                PreviewUpdates shown = card.get();
                if (shown != null) shown.clearPassive();
                if (notifications != null) notifications.cancel(NOTIFICATION);
                unregister();
            } else register();
            observe();
        }
        @Override public void onResume(androidx.lifecycle.LifecycleOwner owner) {
            foreground = true;
            register();
            observe();
        }
        @Override public void onPause(androidx.lifecycle.LifecycleOwner owner) {
            foreground = false;
            invalidate();
            unregister();
            main.removeCallbacks(observe);
        }
        @Override public void onDestroy(androidx.lifecycle.LifecycleOwner owner) {
            onPause(owner);
            owner.getLifecycle().removeObserver(this);
            PASSIVE.remove(activity);
            card.clear();
        }
        private void register() {
            if (!foreground || !enabled() || registered || network == null) return;
            try { network.registerDefaultNetworkCallback(callback); registered = true; }
            catch (RuntimeException unavailable) { registered = false; }
        }
        private void unregister() {
            if (!registered) return;
            registered = false;
            try { network.unregisterNetworkCallback(callback); }
            catch (RuntimeException unavailable) { /* Already disconnected; fail closed. */ }
        }
        private void invalidate() {
            generation++;
            ready = false;
            pending = false;
            if (active != null) active.cancel();
        }
        private void schedule() {
            main.removeCallbacks(observe);
            main.postDelayed(observe, 350);
        }
        private boolean validatedNetwork() {
            try {
                android.net.Network value = network == null ? null : network.getActiveNetwork();
                android.net.NetworkCapabilities caps = value == null ? null : network.getNetworkCapabilities(value);
                return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            } catch (SecurityException denied) { return false; }
        }
        private boolean notificationPermission() {
            return notifications != null && notifications.areNotificationsEnabled()
                    && (Build.VERSION.SDK_INT < 33 || activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED);
        }
        private boolean channelEnabled() {
            if (notifications == null) return false;
            if (Build.VERSION.SDK_INT < 26) return true;
            android.app.NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
            return channel != null && channel.getImportance() != android.app.NotificationManager.IMPORTANCE_NONE;
        }
        private boolean eligible(int snapshot) {
            return snapshot == generation && PreviewUpdateContract.shouldCheckAutomatically(
                    foreground, enabled(), notificationPermission(), channelEnabled(), validatedNetwork());
        }
        private void observe() {
            boolean allowed = registered && eligible(generation);
            if (allowed == ready) return;
            boolean opened = PreviewUpdateContract.opensAutomaticWindow(ready, allowed);
            invalidate();
            ready = allowed;
            pending = opened;
            if (allowed && offered != null) {
                PreviewUpdates shown = card.get();
                if (shown != null) shown.showPassive(offered);
            }
            startPending();
        }
        void manualCheck() {
            generation++;
            pending = false;
            if (active != null) active.cancel();
        }
        private void startPending() {
            if (active != null || !pending || !eligible(generation)) return;
            pending = false;
            int snapshot = generation;
            Operation op = new Operation(() -> eligible(snapshot));
            active = op;
            new Thread(() -> {
                Candidate latest = null;
                if (DISCOVERY.tryLock()) {
                    try {
                        op.ensureActive();
                        latest = discover(op, installedVersion(activity));
                        op.ensureActive();
                    } catch (Exception rejected) { latest = null; }
                    finally { DISCOVERY.unlock(); }
                }
                Candidate result = latest;
                main.post(() -> finish(op, snapshot, result));
            }, "preview-foreground-offer").start();
        }
        private void finish(Operation op, int snapshot, Candidate result) {
            if (active != op) return;
            active = null;
            if (result != null && eligible(snapshot)) {
                offered = result;
                PreviewUpdates shown = card.get();
                if (shown != null) shown.showPassive(result);
                if (result.run > prefs.getInt("offered_preview_run", 0)) postNotification(result.run);
            }
            startPending();
        }
        private void postNotification(int run) {
            if (!eligible(generation)) return;
            Intent destination = new Intent(activity, MainActivity.class)
                    .setAction(BeatDropNavigation.DESTINATION)
                    .putExtra(BeatDropNavigation.DESTINATION, BeatDropNavigation.SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent open = android.app.PendingIntent.getActivity(activity, NOTIFICATION,
                    destination, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            try {
                android.app.Notification.Builder notice = Build.VERSION.SDK_INT >= 26
                        ? new android.app.Notification.Builder(activity, CHANNEL)
                        : new android.app.Notification.Builder(activity);
                notice.setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(activity.getString(R.string.foreground_update_offer_title))
                        .setContentText(activity.getString(R.string.foreground_update_offer_action))
                        .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
                        .setCategory(android.app.Notification.CATEGORY_SYSTEM);
                notifications.notify(NOTIFICATION, notice.build());
                prefs.edit().putInt("offered_preview_run", run).apply();
            } catch (SecurityException revoked) { /* No permission prompt or retry. */ }
        }
    }
    static boolean available(Activity activity) {
        return PreviewUpdateContract.PACKAGE.equals(activity.getPackageName());
    }
    static void add(Activity activity, LinearLayout card) {
        if (available(activity)) new PreviewUpdates(activity, card);
    }
    private MaterialButton button(int label) {
        MaterialButton button = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label);
        button.setAllCaps(false);
        card.addView(button, MaterialUi.spaced(activity, 8));
        return button;
    }
    private void renderIdle() {
        progress.setVisibility(View.GONE);
        boolean pending = RootUpdateSession.pending(activity);
        check.setText(pending ? R.string.preview_root_check_installed : R.string.preview_update_check);
        check.setEnabled(!rootReadbackBusy);
        install.setVisibility(candidate == null ? View.GONE : View.VISIBLE);
        install.setEnabled(candidate != null && !pending);
        if (pending) status.setText(R.string.preview_root_install_pending);
        cancel.setVisibility(View.GONE);
    }
    private Operation begin(int message, boolean download) {
        if (current != null) return null;
        Operation operation = new Operation();
        current = operation;
        status.setText(message);
        progress.setIndeterminate(!download);
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        check.setEnabled(false);
        install.setEnabled(false);
        cancel.setEnabled(true);
        cancel.setVisibility(View.VISIBLE);
        return operation;
    }
    private boolean active(Operation operation) {
        return current == operation && card.isAttachedToWindow() && !activity.isDestroyed();
    }
    private void report(Operation operation, Runnable change) {
        activity.runOnUiThread(() -> {
            if (active(operation) && !operation.canceled()) change.run();
        });
    }
    private void finish(Operation operation, int message, Candidate result) {
        activity.runOnUiThread(() -> {
            if (!active(operation)) return;
            current = null;
            candidate = result;
            status.setText(operation.canceled() ? R.string.preview_update_canceled : message);
            renderIdle();
        });
    }
    private void check() {
        if (current != null || rootReadbackBusy) return;
        if (RootUpdateSession.pending(activity)) {
            checkInstalledVersion(true);
            return; // Only a definitive failed prior attempt may resume this explicit Check.
        }
        offer.manualCheck();
        passiveCandidate = false;
        candidate = null;
        Operation operation = begin(R.string.preview_update_checking, false);
        new Thread(() -> {
            try {
                long installed = installedVersion(activity);
                Candidate latest;
                DISCOVERY.lockInterruptibly();
                try {
                    operation.ensureActive();
                    latest = discover(operation, installed);
                } finally { DISCOVERY.unlock(); }
                operation.ensureActive();
                activity.runOnUiThread(() -> {
                    if (!active(operation)) return;
                    current = null;
                    candidate = operation.canceled() ? null : latest;
                    if (operation.canceled()) status.setText(R.string.preview_update_canceled);
                    else if (latest == null) status.setText(R.string.preview_update_current);
                    else status.setText(activity.getString(R.string.preview_update_found, latest.run));
                    renderIdle();
                });
            } catch (UntrustedInstalled failure) {
                finish(operation, R.string.preview_update_reinstall, null);
            } catch (Exception failure) {
                if (operation.canceled()) {
                    finish(operation, R.string.preview_update_canceled, null);
                    return;
                }
                DiscoveryFailure diagnosed = failure instanceof DiscoveryFailure d ? d
                        : new DiscoveryFailure("installed_identity", failure);
                android.util.Log.w("BeatDropUpdates", "CHECK stage=" + diagnosed.stage + " reason=" + diagnosed.reason);
                finish(operation, PreviewUpdateContract.isCheckConnectionFailure(diagnosed.reason)
                        ? R.string.preview_update_check_connection : R.string.preview_update_check_unavailable, null);
            }
        }, "preview-update-check").start();
    }
    private void install() {
        Candidate target = candidate;
        if (target == null || current != null || RootUpdateSession.pending(activity)) return;
        // A root hint is only a routing preference; the manager must still authorize
        // a live restricted capability after this exact APK is verified.
        boolean rootHint = RootUpdateSession.installRootHint(activity);
        if (!rootHint && !activity.getPackageManager().canRequestPackageInstalls()) {
            status.setText(R.string.preview_update_permission);
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException failure) {
                status.setText(R.string.preview_update_failed);
            }
            return;
        }
        Operation operation = begin(R.string.preview_update_downloading, true);
        new Thread(() -> {
            File file = null;
            try {
                file = downloadVerified(activity, target, operation,
                        n -> report(operation, () -> progress.setProgressCompat(n, true)));
                File verified = file;
                VerifiedUpdate exact = makeRootToken(activity, verified, target, rootHint);
                activity.runOnUiThread(() -> {
                    if (!active(operation) || operation.canceled()) {
                        verified.delete();
                        if (active(operation)) finish(operation, R.string.preview_update_canceled, target);
                        return;
                    }
                    // This explicit Download & Install press is the sole in-app
                    // approval. The root manager still controls the fresh capability.
                    if (!installForeground()) {
                        verified.delete();
                        finish(operation, R.string.preview_update_canceled, target);
                        return;
                    }
                    if (exact == null) {
                        if (rootHint) android.util.Log.w("BeatDropUpdates",
                                "INSTALL root=TOKEN_UNAVAILABLE");
                        completeInstall(operation, target, verified, exact, null);
                        return;
                    }
                    operation.rootGrant = RootUpdateSession.acquireForInstall(activity, exact,
                            grant -> completeInstall(operation, target, verified, exact, grant));
                });
                file = null; // Owned by the installer handoff callback from here.
            } catch (UntrustedInstalled failure) {
                finish(operation, R.string.preview_update_reinstall, target);
            } catch (Exception failure) {
                finish(operation, R.string.preview_update_failed, target);
            } finally {
                if (file != null) file.delete();
            }
        }, "preview-update-install").start();
    }
    private boolean installForeground() {
        return activity instanceof androidx.lifecycle.LifecycleOwner owner
                && owner.getLifecycle().getCurrentState().isAtLeast(
                        androidx.lifecycle.Lifecycle.State.RESUMED);
    }
    private void completeInstall(Operation operation, Candidate target, File verified,
            VerifiedUpdate exact, RootUpdateSession.Grant grant) {
        if (active(operation) && !operation.canceled() && !installForeground()
                && installResumeWaits++ < 480) {
            /* The root-manager prompt is covering us. That approval press is
               the one approval: wait for resume instead of canceling the
               verified install or asking again in the system installer. */
            card.postDelayed(() -> completeInstall(operation, target, verified, exact, grant), 250);
            return;
        }
        installResumeWaits = 0;
        operation.rootGrant = null;
        if (!active(operation) || operation.canceled() || !installForeground()) {
            if (grant != null) grant.close();
            verified.delete();
            if (active(operation)) finish(operation, R.string.preview_update_canceled, target);
            return;
        }
        // Fail before either handoff if the private staged file disappeared or changed size.
        if (!verified.isFile() || verified.length() != target.size) {
            if (grant != null) grant.close();
            verified.delete();
            finish(operation, R.string.preview_update_failed, null);
            return;
        }
        // No fallback across another claimed or ambiguous attempt, even if acquisition
        // itself returned no authority for this operation.
        if (RootUpdateSession.pending(activity)) {
            if (grant != null) grant.close();
            verified.delete();
            current = null;
            renderIdle();
            return;
        }
        RootUpdateSession.Start root = grant == null ? RootUpdateSession.Start.SYSTEM
                : RootUpdateSession.start(activity, exact, grant, this::showRootDisposition);
        if (root != RootUpdateSession.Start.SYSTEM) {
            if (root == RootUpdateSession.Start.BLOCKED) {
                grant.close();
                verified.delete();
            }
            status.setText(RootUpdateSession.pending(activity)
                    ? R.string.preview_root_install_pending : R.string.preview_update_failed);
            current = null;
            renderIdle();
            return; // Never fall back after a claim, block, or uncertain installation.
        }
        if (grant != null) grant.close();
        if (exact != null) android.util.Log.i("BeatDropUpdates", "INSTALL root=UNAVAILABLE_BEFORE_CLAIM");
        // Acquisition may have delayed this fallback for up to 20 seconds. Reverify the
        // exact staged bytes, signer, package and newer version on a worker before exposing
        // even the ordinary install URI. Never trust previously verified bytes after waiting.
        new Thread(() -> {
            try {
                operation.ensureActive();
                long modified = verified.lastModified();
                if (modified <= 0 || !verified.isFile() || verified.length() != target.size)
                    throw new IOException("Staged update unavailable");
                verifyApk(activity, target, verified, operation);
                if (!verified.isFile() || verified.length() != target.size
                        || verified.lastModified() != modified)
                    throw new IOException("Staged update changed during verification");
                activity.runOnUiThread(() -> handOffOrdinary(operation, target, verified, modified));
            } catch (Exception unavailable) {
                verified.delete();
                finish(operation, R.string.preview_update_failed, null);
            }
        }, "preview-update-reverify").start();
    }

    private void handOffOrdinary(Operation operation, Candidate target, File verified, long modified) {
        if (!active(operation) || operation.canceled() || !installForeground()) {
            verified.delete();
            if (active(operation)) finish(operation, R.string.preview_update_canceled, target);
            return;
        }
        if (RootUpdateSession.pending(activity)) {
            verified.delete();
            current = null;
            renderIdle();
            return;
        }
        if (!verified.isFile() || verified.length() != target.size
                || verified.lastModified() != modified) {
            verified.delete();
            finish(operation, R.string.preview_update_failed, null);
            return;
        }
        // Only the ordinary installer requires Android unknown-app permission.
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            verified.delete();
            current = null;
            status.setText(R.string.preview_update_permission);
            renderIdle();
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException failure) { status.setText(R.string.preview_update_failed); }
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".updates", verified);
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("APK", uri));
            activity.startActivity(intent);
            status.setText(R.string.preview_update_installer);
        } catch (RuntimeException failure) {
            verified.delete();
            status.setText(R.string.preview_update_failed);
        }
        current = null;
        renderIdle();
    }
    private static File downloadVerified(Activity activity, Candidate target,
            Operation operation, IntConsumer progress) throws Exception {
        if (installedVersion(activity) >= PreviewUpdateContract.version(target.run))
            throw new IOException("Update is no longer newer");
        File dir = new File(activity.getCacheDir(), "verified-preview");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cache unavailable");
        File file = File.createTempFile("preview-", ".apk", dir);
        try {
            try (OutputStream output = new FileOutputStream(file)) {
                long count = fetch(PreviewUpdateContract.url(target.run,
                        PreviewUpdateContract.apkName(target.run)), false, target.size,
                        operation, output, progress, target.size);
                if (count != target.size) throw new IOException("Wrong APK size");
            }
            operation.ensureActive();
            verifyApk(activity, target, file, operation);
            return file;
        } catch (Exception failure) {
            file.delete();
            throw failure;
        }
    }
    private static VerifiedUpdate makeRootToken(Activity activity, File file, Candidate target, boolean eligible) {
        if (!eligible) return null;
        try { return new VerifiedUpdate(file, target, installedIdentity(activity, true)); }
        catch (Exception unavailable) { return null; } // Ordinary installer before any Root attempt.
    }

    /** In-process proof token, constructed only after downloadVerified succeeded. */
    static final class VerifiedUpdate {
        final File file;
        final long size, version;
        final String digest, versionName;
        final InstalledIdentity before;
        private VerifiedUpdate(File file, Candidate target, InstalledIdentity before) throws IOException {
            this.file = file;
            this.size = target.size;
            this.version = PreviewUpdateContract.version(target.run);
            this.versionName = PreviewUpdateContract.versionName(target.run);
            this.digest = target.digest;
            this.before = before;
            if (before.version >= version) throw new IOException("Update is no longer newer");
        }
    }
    private static final class Candidate {
        final int run;
        final long size;
        final String digest;
        Candidate(int run, long size, String digest) {
            this.run = run; this.size = size; this.digest = digest;
        }
    }
    private static Candidate discover(Operation op, long installed) throws Exception {
        try {
            return discoverManifest(op, installed);
        } catch (Exception manifestFailure) {
            op.ensureActive();
            if (manifestFailure instanceof DiscoveryFailure failure) {
                android.util.Log.w("BeatDropUpdates", "CHECK manifest stage=" + failure.stage
                        + " reason=" + failure.reason);
            }
            // No channel manifest yet, or a transient failure reading it:
            // fall back to the GitHub API release feed.
            return discoverFeed(op, installed);
        }
    }

    private static Candidate discoverManifest(Operation op, long installed) throws Exception {
        String stage = "manifest_http";
        try {
            String text = read(PreviewUpdateContract.MANIFEST_URL, false, 1024, op);
            stage = "manifest_parse";
            PreviewUpdateContract.Manifest manifest = PreviewUpdateContract.manifest(text);
            int run = (int) manifest.run;
            if (!PreviewUpdateContract.needsPreviewOffer(run, installed)) return null;
            stage = "checksum_http";
            String checksumText = read(PreviewUpdateContract.url(run, "SHA256SUMS"), false, 1024, op);
            stage = "checksum_parse";
            if (!manifest.digest.equals(PreviewUpdateContract.checksum(checksumText, run))) {
                throw new IOException("Manifest checksum mismatch");
            }
            return new Candidate(run, manifest.size, manifest.digest);
        } catch (Exception failure) {
            throw new DiscoveryFailure(stage, failure);
        }
    }

    private static Candidate discoverFeed(Operation op, long installed) throws Exception {
        String stage = "feed_http";
        try {
            String feed = read(FEED, true, 4 * 1024 * 1024, op);
            stage = "feed_parse";
            JSONArray list = new JSONArray(feed);
            JSONObject latest = null;
            int run = -1;
            for (int i = 0; i < list.length(); i++) {
                JSONObject release = list.getJSONObject(i);
                int n = PreviewUpdateContract.run(release.optString("tag_name"));
                if (n > run && !release.optBoolean("draft", true) && release.optBoolean("prerelease", false)) {
                    latest = release;
                    run = n;
                }
            }
            if (latest == null) throw new IOException("No public Preview release");
            if (!PreviewUpdateContract.needsPreviewOffer(run, installed)) return null;
            stage = "asset_metadata";
            JSONObject apk = asset(latest, run, PreviewUpdateContract.apkName(run));
            JSONObject checksum = asset(latest, run, "SHA256SUMS");
            long size = apk.getLong("size");
            if (size <= 0 || size > PreviewUpdateContract.MAX_APK || checksum.getLong("size") > 1024)
                throw new IOException("Unexpected asset size");
            stage = "checksum_http";
            String checksumText = read(PreviewUpdateContract.url(run, "SHA256SUMS"), false, 1024, op);
            stage = "checksum_parse";
            String digest = PreviewUpdateContract.checksum(checksumText, run);
            return new Candidate(run, size, digest);
        } catch (Exception failure) { throw new DiscoveryFailure(stage, failure); }
    }
    private static JSONObject asset(JSONObject release, int run, String name) throws Exception {
        JSONArray assets = release.getJSONArray("assets");
        JSONObject found = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject item = assets.getJSONObject(i);
            if (!name.equals(item.optString("name"))) continue;
            if (found != null || !"uploaded".equals(item.optString("state"))
                    || !PreviewUpdateContract.url(run, name).equals(item.optString("browser_download_url")))
                throw new IOException("Ambiguous or invalid release asset");
            found = item;
        }
        if (found == null) throw new IOException("Missing release asset");
        return found;
    }
    private static String read(String url, boolean api, long max, Operation op) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        fetch(url, api, max, op, output, n -> {}, 0);
        return output.toString(StandardCharsets.UTF_8.name());
    }
    private static long fetch(String address, boolean api, long max, Operation op,
            OutputStream out, IntConsumer progress, long expectedSize) throws Exception {
        URL url = new URL(address);
        for (int redirects = 0; redirects <= 4; redirects++) {
            op.ensureActive();
            String host = url.getHost();
            boolean allowed = api ? "api.github.com".equals(host)
                    : "github.com".equals(host) || "release-assets.githubusercontent.com".equals(host)
                    || "objects.githubusercontent.com".equals(host);
            if (!allowed || !"https".equals(url.getProtocol()) || url.getUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 443))
                throw new IOException("Disallowed download host");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            op.connection = conn;
            try {
                op.ensureActive();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(TIMEOUT);
                conn.setReadTimeout(TIMEOUT);
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("User-Agent", "BeatDrop-Preview-Updater");
                if (api) conn.setRequestProperty("Accept", "application/vnd.github+json");
                int code = conn.getResponseCode();
                if (!api && (code == 301 || code == 302 || code == 303 || code == 307 || code == 308)) {
                    String location = conn.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing redirect");
                    url = new URL(url, location);
                    continue;
                }
                if (code != 200) throw new ReleaseHttpFailure(code);
                long advertised = conn.getContentLengthLong();
                if (advertised > max || (expectedSize > 0 && advertised > 0 && advertised != expectedSize))
                    throw new IOException("Unexpected download size");
                long count = 0;
                int previous = -1;
                byte[] buffer = new byte[65536];
                try (InputStream input = conn.getInputStream()) {
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        op.ensureActive();
                        count += read;
                        if (count > max) throw new IOException("Download too large");
                        out.write(buffer, 0, read);
                        if (expectedSize > 0) {
                            int percent = (int) (count * 100 / expectedSize);
                            if (percent != previous) { progress.accept(percent); previous = percent; }
                        }
                    }
                }
                op.ensureActive();
                return count;
            } finally {
                op.connection = null;
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }
    private static int flags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }
    private static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }
    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte value : bytes) out.append(Character.forDigit((value >> 4) & 15, 16))
                .append(Character.forDigit(value & 15, 16));
        return out.toString();
    }
    private static void verifySigner(PackageInfo info) throws Exception {
        if (info == null || !PreviewUpdateContract.PACKAGE.equals(info.packageName))
            throw new IOException("Wrong APK package");
        Signature[] signers;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null || info.signingInfo.hasMultipleSigners())
                throw new IOException("Wrong APK signing identity");
            signers = info.signingInfo.getApkContentsSigners();
        } else signers = info.signatures;
        if (signers == null || signers.length != 1 || !PreviewUpdateContract.CERT.equals(
                hex(MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray()))))
            throw new IOException("Untrusted APK certificate");
    }
    /** Installed build is not official-signed; only a clean reinstall fixes it. */
    private static final class ReleaseHttpFailure extends IOException {
        final int code;
        ReleaseHttpFailure(int code) { super("Release request failed"); this.code = code; }
    }
    /** Allowlisted failure categories only. Never log request headers, URLs, body, or exception text. */
    private static final class DiscoveryFailure extends IOException {
        final String stage, reason;
        DiscoveryFailure(String stage, Exception failure) {
            super("Update check failed");
            this.stage = stage;
            if (failure instanceof ReleaseHttpFailure http) reason = "HTTP_" + http.code;
            else if (failure instanceof java.net.UnknownHostException) reason = "DNS";
            else if (failure instanceof java.net.SocketTimeoutException) reason = "TIMEOUT";
            else if (failure instanceof java.net.ConnectException || failure instanceof java.net.NoRouteToHostException) reason = "CONNECTION";
            else if (failure instanceof javax.net.ssl.SSLException) reason = "TLS";
            else if (failure instanceof org.json.JSONException || failure instanceof IllegalArgumentException) reason = "INVALID_DATA";
            else if (failure instanceof SecurityException || failure instanceof PackageManager.NameNotFoundException) reason = "INSTALLED_IDENTITY";
            else if (failure instanceof IOException) reason = "IO";
            else reason = "UNAVAILABLE";
        }
    }
    private static final class UntrustedInstalled extends IOException {
        UntrustedInstalled() { super("Installed Preview is not official-signed"); }
    }
    static final class InstalledIdentity {
        final long version, firstInstallTime;
        final int uid;
        final String versionName, sourceDir, sha256;
        InstalledIdentity(PackageInfo info, String digest) throws IOException {
            if (info.applicationInfo == null || info.applicationInfo.sourceDir == null
                    || info.versionName == null || info.firstInstallTime <= 0
                    || (info.applicationInfo.splitSourceDirs != null && info.applicationInfo.splitSourceDirs.length != 0))
                throw new IOException("Incomplete installed Preview identity");
            version = version(info);
            versionName = info.versionName;
            uid = info.applicationInfo.uid;
            firstInstallTime = info.firstInstallTime;
            sourceDir = info.applicationInfo.sourceDir;
            sha256 = digest;
        }
        boolean sameMetadata(InstalledIdentity other) {
            return other != null && version == other.version && uid == other.uid
                    && firstInstallTime == other.firstInstallTime && versionName.equals(other.versionName)
                    && sourceDir.equals(other.sourceDir);
        }
    }

    /** Verify actual own installed package and bytes; no acceptance from version code alone. */
    static InstalledIdentity installedIdentity(Activity activity, boolean hash) throws Exception {
        PackageManager manager = activity.getPackageManager();
        PackageInfo first = manager.getPackageInfo(PreviewUpdateContract.PACKAGE, flags());
        verifySigner(first);
        InstalledIdentity before = new InstalledIdentity(first, null);
        if (!hash) return before;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = new byte[65536];
        long count = 0;
        try (InputStream input = new java.io.FileInputStream(before.sourceDir)) {
            for (int n; (n = input.read(bytes)) != -1;) {
                count += n;
                if (count > PreviewUpdateContract.MAX_APK) throw new IOException("Oversize installed Preview");
                digest.update(bytes, 0, n);
            }
        }
        if (count <= 0) throw new IOException("Empty installed Preview");
        PackageInfo after = manager.getPackageInfo(PreviewUpdateContract.PACKAGE, flags());
        verifySigner(after);
        InstalledIdentity observed = new InstalledIdentity(after, hex(digest.digest()));
        if (!before.sameMetadata(observed)) throw new IOException("Installed Preview changed during verification");
        return observed;
    }

    static long installedVersion(Activity activity) throws Exception {
        PackageInfo installed = activity.getPackageManager().getPackageInfo(
                PreviewUpdateContract.PACKAGE, flags());
        try {
            verifySigner(installed);
        } catch (IOException untrusted) {
            throw new UntrustedInstalled();
        }
        return version(installed);
    }
    private static void verifyApk(Activity activity, Candidate target, File file, Operation op)
            throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        try (InputStream input = new java.io.FileInputStream(file)) {
            int size;
            while ((size = input.read(buffer)) != -1) {
                op.ensureActive();
                digest.update(buffer, 0, size);
            }
        }
        if (!target.digest.equals(hex(digest.digest()))) throw new IOException("APK checksum mismatch");
        PackageInfo info = activity.getPackageManager().getPackageArchiveInfo(file.getPath(), flags());
        verifySigner(info);
        if (version(info) != PreviewUpdateContract.version(target.run)
                || !PreviewUpdateContract.versionName(target.run).equals(info.versionName)
                || version(info) <= installedVersion(activity))
            throw new IOException("Wrong APK version");
        op.ensureActive();
    }
    private static final class Operation {
        private final AtomicBoolean stopped = new AtomicBoolean();
        private final java.util.function.BooleanSupplier eligible;
        Operation() { this(() -> true); }
        Operation(java.util.function.BooleanSupplier eligible) { this.eligible = eligible; }
        volatile HttpURLConnection connection;
        RootUpdateSession.Grant rootGrant; // Main-thread only; pending pre-claim capability.
        boolean canceled() { return stopped.get(); }
        void cancel() {
            stopped.set(true);
            if (rootGrant != null) { rootGrant.close(); rootGrant = null; }
            HttpURLConnection conn = connection;
            if (conn != null) new Thread(conn::disconnect, "preview-update-cancel").start();
        }
        void ensureActive() throws IOException {
            if (canceled() || !eligible.getAsBoolean()) throw new IOException("Canceled");
        }
    }
}
