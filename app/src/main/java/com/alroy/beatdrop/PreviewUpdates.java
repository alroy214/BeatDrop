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

    private PreviewUpdates(Activity activity, LinearLayout card) {
        this.activity = activity;
        this.card = card;
        offer = passive(activity);
        com.google.android.material.checkbox.MaterialCheckBox automatic =
                new com.google.android.material.checkbox.MaterialCheckBox(activity);
        automatic.setText(R.string.foreground_update_offer_enabled);
        automatic.setChecked(offer.enabled());
        automatic.setOnCheckedChangeListener((button, enabled) -> offer.setEnabled(enabled));
        card.addView(automatic, MaterialUi.spaced(activity, 4));
        status = new TextView(activity);
        status.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        status.setLineSpacing(0, 1.15f);
        card.addView(status, MaterialUi.spaced(activity, 4));
        progress = new LinearProgressIndicator(activity);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        card.addView(progress, MaterialUi.spaced(activity, 12));
        check = button(R.string.preview_update_check);
        install = button(R.string.preview_update_install);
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

    static boolean rootGranted(Activity activity) {
        return TierDetector.rootState(activity) == CapabilityTier.RootState.GRANTED;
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
        check.setEnabled(true);
        install.setVisibility(candidate == null ? View.GONE : View.VISIBLE);
        install.setEnabled(candidate != null);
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
        if (current != null) return;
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
                finish(operation, R.string.preview_update_failed, null);
            }
        }, "preview-update-check").start();
    }
    private void install() {
        Candidate target = candidate;
        if (target == null || current != null) return;
        if (!rootGranted(activity)
                && !activity.getPackageManager().canRequestPackageInstalls()) {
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
                activity.runOnUiThread(() -> {
                    if (!active(operation) || operation.canceled()) {
                        verified.delete();
                        if (active(operation)) finish(operation, R.string.preview_update_canceled, target);
                        return;
                    }
                    if (rootGranted(activity)) {
                        // Verified APK + granted root: install silently, no
                        // installer confirmation press. Failure falls back
                        // to the manual button below.
                        status.setText(R.string.preview_update_installing);
                        RootActions.installApk(verified, (ok, detail) -> {
                            verified.delete();
                            if (!active(operation)) return;
                            current = null;
                            if (ok) {
                                candidate = null;
                                status.setText(R.string.preview_update_installed);
                            } else {
                                status.setText(R.string.preview_update_failed);
                            }
                            renderIdle();
                        });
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
    private static final class Candidate {
        final int run;
        final long size;
        final String digest;
        Candidate(int run, long size, String digest) {
            this.run = run; this.size = size; this.digest = digest;
        }
    }
    private static Candidate discover(Operation op, long installed) throws Exception {
        JSONArray list = new JSONArray(read(FEED, true, 4 * 1024 * 1024, op));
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
        if (PreviewUpdateContract.version(run) <= installed) return null;
        JSONObject apk = asset(latest, run, PreviewUpdateContract.apkName(run));
        JSONObject checksum = asset(latest, run, "SHA256SUMS");
        long size = apk.getLong("size");
        if (size <= 0 || size > PreviewUpdateContract.MAX_APK || checksum.getLong("size") > 1024)
            throw new IOException("Unexpected asset size");
        String digest = PreviewUpdateContract.checksum(
                read(PreviewUpdateContract.url(run, "SHA256SUMS"), false, 1024, op), run);
        return new Candidate(run, size, digest);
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
                if (code != 200) throw new IOException("Release request failed");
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
    private static final class UntrustedInstalled extends IOException {
        UntrustedInstalled() { super("Installed Preview is not official-signed"); }
    }
    private static long installedVersion(Activity activity) throws Exception {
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
        boolean canceled() { return stopped.get(); }
        void cancel() {
            stopped.set(true);
            HttpURLConnection conn = connection;
            if (conn != null) new Thread(conn::disconnect, "preview-update-cancel").start();
        }
        void ensureActive() throws IOException {
            if (canceled() || !eligible.getAsBoolean()) throw new IOException("Canceled");
        }
    }
}package com.alroy.beatdrop;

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

    private PreviewUpdates(Activity activity, LinearLayout card) {
        this.activity = activity;
        this.card = card;
        offer = passive(activity);
        com.google.android.material.checkbox.MaterialCheckBox automatic =
                new com.google.android.material.checkbox.MaterialCheckBox(activity);
        automatic.setText(R.string.foreground_update_offer_enabled);
        automatic.setChecked(offer.enabled());
        automatic.setOnCheckedChangeListener((button, enabled) -> offer.setEnabled(enabled));
        card.addView(automatic, MaterialUi.spaced(activity, 4));
        status = new TextView(activity);
        status.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        status.setLineSpacing(0, 1.15f);
        card.addView(status, MaterialUi.spaced(activity, 4));
        progress = new LinearProgressIndicator(activity);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        card.addView(progress, MaterialUi.spaced(activity, 12));
        check = button(R.string.preview_update_check);
        install = button(R.string.preview_update_install);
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

    static boolean rootGranted(Activity activity) {
        return TierDetector.rootState(activity) == CapabilityTier.RootState.GRANTED;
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
            invalidate();
            ready = allowed;
            pending = allowed;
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
        check.setEnabled(true);
        install.setVisibility(candidate == null ? View.GONE : View.VISIBLE);
        install.setEnabled(candidate != null);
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
        if (current != null) return;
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
                finish(operation, R.string.preview_update_failed, null);
            }
        }, "preview-update-check").start();
    }
    private void install() {
        Candidate target = candidate;
        if (target == null || current != null) return;
        if (!rootGranted(activity)
                && !activity.getPackageManager().canRequestPackageInstalls()) {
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
                activity.runOnUiThread(() -> {
                    if (!active(operation) || operation.canceled()) {
                        verified.delete();
                        if (active(operation)) finish(operation, R.string.preview_update_canceled, target);
                        return;
                    }
                    if (rootGranted(activity)) {
                        // Verified APK + granted root: install silently, no
                        // installer confirmation press. Failure falls back
                        // to the manual button below.
                        status.setText(R.string.preview_update_installing);
                        RootActions.installApk(verified, (ok, detail) -> {
                            verified.delete();
                            if (!active(operation)) return;
                            current = null;
                            if (ok) {
                                candidate = null;
                                status.setText(R.string.preview_update_installed);
                            } else {
                                status.setText(R.string.preview_update_failed);
                            }
                            renderIdle();
                        });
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
    private static final class Candidate {
        final int run;
        final long size;
        final String digest;
        Candidate(int run, long size, String digest) {
            this.run = run; this.size = size; this.digest = digest;
        }
    }
    private static Candidate discover(Operation op, long installed) throws Exception {
        JSONArray list = new JSONArray(read(FEED, true, 4 * 1024 * 1024, op));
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
        if (PreviewUpdateContract.version(run) <= installed) return null;
        JSONObject apk = asset(latest, run, PreviewUpdateContract.apkName(run));
        JSONObject checksum = asset(latest, run, "SHA256SUMS");
        long size = apk.getLong("size");
        if (size <= 0 || size > PreviewUpdateContract.MAX_APK || checksum.getLong("size") > 1024)
            throw new IOException("Unexpected asset size");
        String digest = PreviewUpdateContract.checksum(
                read(PreviewUpdateContract.url(run, "SHA256SUMS"), false, 1024, op), run);
        return new Candidate(run, size, digest);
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
                if (code != 200) throw new IOException("Release request failed");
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
    private static final class UntrustedInstalled extends IOException {
        UntrustedInstalled() { super("Installed Preview is not official-signed"); }
    }
    private static long installedVersion(Activity activity) throws Exception {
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
        boolean canceled() { return stopped.get(); }
        void cancel() {
            stopped.set(true);
            HttpURLConnection conn = connection;
            if (conn != null) new Thread(conn::disconnect, "preview-update-cancel").start();
        }
        void ensureActive() throws IOException {
            if (canceled() || !eligible.getAsBoolean()) throw new IOException("Canceled");
        }
    }
}
