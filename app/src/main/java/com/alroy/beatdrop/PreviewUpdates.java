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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

final class PreviewUpdates {
    private static final String FEED = "https://api.github.com/repos/alroy214/BeatDrop/releases?per_page=100";
    private static final int TIMEOUT = 15000;
    private static final ReentrantLock DISCOVERY_LOCK = new ReentrantLock();
    private final Activity activity;
    private final LinearLayout card;
    private final TextView status;
    private final MaterialButton check, install, cancel;
    private final LinearProgressIndicator progress;
    private Candidate candidate;
    private Operation current;

    static boolean autoCheckEnabled(Activity activity) {
        return activity.getSharedPreferences("preview_updates", Activity.MODE_PRIVATE)
                .getBoolean("auto_check", true);
    }

    private PreviewUpdates(Activity activity, LinearLayout card) {
        this.activity = activity;
        this.card = card;
        // Automatic check switch, default ON, persisted. Off stops
        // automatic checks only; manual Check updates still works
        // and Install always needs its press.
        LinearLayout autoRow = new LinearLayout(activity);
        autoRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView autoLabel = new TextView(activity);
        autoLabel.setText(R.string.preview_update_auto_check);
        autoLabel.setTextAppearance(
                R.style.TextAppearance_BeatDrop_RowTitle);
        autoRow.addView(autoLabel, new LinearLayout.LayoutParams(0, -2, 1));
        com.google.android.material.materialswitch.MaterialSwitch autoSwitch =
                new com.google.android.material.materialswitch.MaterialSwitch(activity);
        autoSwitch.setChecked(autoCheckEnabled(activity));
        // Same switch standard as Setup: check in the thumb only
        // while on, never on an off switch.
        if (autoSwitch.isChecked())
            autoSwitch.setThumbIconResource(R.drawable.ic_check);
        else autoSwitch.setThumbIconDrawable(null);
        autoSwitch.setContentDescription(
                activity.getString(R.string.preview_update_auto_check));
        autoSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (checked) autoSwitch.setThumbIconResource(R.drawable.ic_check);
            else autoSwitch.setThumbIconDrawable(null);
            activity.getSharedPreferences("preview_updates", Activity.MODE_PRIVATE)
                    .edit().putBoolean("auto_check", checked).apply();
            if (checked) check();
            else if (current != null) current.cancel();
        });
        autoRow.addView(autoSwitch);
        card.addView(autoRow, MaterialUi.spaced(activity, 4));
        status = new TextView(activity);
        status.setTextAppearance(R.style.TextAppearance_BeatDrop_Body);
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
        // One press total: check runs on open when the automatic
        // check switch is on, Install is the single approval press
        // (not zero, not two). Never auto-install on entry/open.
        if (autoCheckEnabled(activity)) card.post(this::check);
        card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) {}
            public void onViewDetachedFromWindow(View view) {
                if (current != null) {
                    current.cancel();
                    status.setText(R.string.preview_update_canceled);
                }
                current = null;
                renderIdle();
            }
        });
    }

    private static final java.util.concurrent.atomic.AtomicBoolean AUTO_RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean();
    /**
     * Foreground check only (5-minute throttle): notify that an
     * update exists, never download or install. Installing always
     * needs the Install press in Settings, root or not; there is no
     * silent or root install path.
     */
    static void maybeAutoUpdate(Activity activity) {
        if (!available(activity) || !autoCheckEnabled(activity)) return;
        android.content.SharedPreferences prefs =
                activity.getSharedPreferences("preview_updates", Activity.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - prefs.getLong("last_auto_check", 0) < 5L * 60 * 1000) return;
        if (!AUTO_RUNNING.compareAndSet(false, true)) return;
        prefs.edit().putLong("last_auto_check", now).apply();
        new Thread(() -> {
            try {
                Candidate latest = discover(new Operation(), installedVersion(activity));
                if (latest != null) toast(activity,
                        activity.getString(R.string.preview_update_found, latest.run));
            } catch (Exception ignored) {
            } finally { AUTO_RUNNING.set(false); }
        }, "preview-auto-update").start();
    }
    private static void toast(Activity activity, String text) {
        activity.runOnUiThread(() -> {
            if (!activity.isDestroyed())
                android.widget.Toast.makeText(activity, text,
                        android.widget.Toast.LENGTH_LONG).show();
        });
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
        candidate = null;
        Operation operation = begin(R.string.preview_update_checking, false);
        new Thread(() -> {
            try {
                long installed = installedVersion(activity);
                Candidate latest = discoverManually(operation, installed);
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
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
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
                    // The Install press is the approval; the verified
                    // APK always goes to the system installer. No
                    // silent/root install, even with root granted.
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
    private static Candidate discoverManually(Operation op, long installed) throws Exception {
        while (!DISCOVERY_LOCK.tryLock(100, TimeUnit.MILLISECONDS)) op.ensureActive();
        try {
            op.ensureActive();
            return discover(op, installed);
        } finally {
            DISCOVERY_LOCK.unlock();
        }
    }

    /** Read-only, worker-thread entry point. Caller supplies live permission and connectivity
     * eligibility and must recheck it before displaying a notification. Never installs an APK. */
    static Integer discoverAutomaticOffer(Activity activity, BooleanSupplier eligible) {
        if (!available(activity) || !eligible.getAsBoolean() || !DISCOVERY_LOCK.tryLock()) return null;
        try {
            Operation op = new Operation(eligible);
            op.ensureActive();
            long installed = installedVersion(activity);
            Candidate latest = discover(op, installed);
            op.ensureActive();
            return latest == null ? null : latest.run;
        } catch (Exception failure) {
            return null;
        } finally {
            DISCOVERY_LOCK.unlock();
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
                op.ensureActive();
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
                    while (true) {
                        op.ensureActive();
                        read = input.read(buffer);
                        if (read == -1) break;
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
        private final BooleanSupplier eligible;
        Operation() { this(() -> true); }
        Operation(BooleanSupplier eligible) { this.eligible = eligible; }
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
