package com.alroy.beatdrop;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.google.android.material.button.MaterialButton;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** User-driven official Preview updates; no feed is contacted until the button is tapped. */
final class PreviewUpdater {
    private static final String ORIGIN = "https://alroy214.github.io/beatdrop/";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final int META_LIMIT = 4096;

    static void check(androidx.fragment.app.FragmentActivity activity, MaterialButton button) {
        if (!PreviewUpdateGate.PACKAGE.equals(activity.getPackageName()) || !button.isAttachedToWindow()) return;
        button.setEnabled(false);
        new Thread(() -> {
            File candidate = null;
            try {
                PackageManager pm = activity.getPackageManager();
                PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), signingFlags());
                String installedSigner = signer(installed);
                if (!PreviewUpdateGate.SIGNER.equals(installedSigner)) {
                    finish(activity, button, activity.getString(R.string.preview_update_unofficial), null);
                    return;
                }
                JSONObject metadata = new JSONObject(readManifest());
                long version = exactLong(metadata, "versionCode");
                long length = exactLong(metadata, "size");
                Object hash = metadata.get("sha256");
                if (metadata.length() != 3 || version <= 100000 || version > Integer.MAX_VALUE
                        || length <= 0 || length > PreviewUpdateGate.MAX_BYTES
                        || !(hash instanceof String) || !((String) hash).matches("[0-9a-f]{64}")) {
                    throw new IOException("Invalid manifest");
                }
                if (version <= code(installed)) {
                    finish(activity, button, activity.getString(R.string.preview_update_current), null);
                    return;
                }
                if (!pm.canRequestPackageInstalls()) {
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed() || !button.isAttachedToWindow()) return;
                        button.setEnabled(true);
                        new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                                .setMessage(activity.getString(R.string.preview_update_permission))
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(android.R.string.ok, (d, w) -> {
                                    try {
                                        activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                Uri.parse("package:" + activity.getPackageName())));
                                    } catch (android.content.ActivityNotFoundException ignored) {
                                        Toast.makeText(activity, activity.getString(R.string.preview_update_settings_unavailable), Toast.LENGTH_LONG).show();
                                    }
                                }).show();
                    });
                    return;
                }
                File dir = new File(activity.getCacheDir(), "preview-updates");
                if ((!dir.isDirectory() && !dir.mkdir()) || !dir.isDirectory()) throw new IOException();
                File[] existing = dir.listFiles();
                if (existing != null) for (File item : existing) {
                    if (item.lastModified() < System.currentTimeMillis() - 86_400_000L) item.delete();
                }
                candidate = File.createTempFile("candidate-", ".apk", dir);
                download("apk/BeatDrop.Preview." + (version - 100000) + ".apk", candidate, length);
                try (InputStream in = new FileInputStream(candidate)) {
                    if (!PreviewUpdateGate.matchesDownloadedBytes(in, length, (String) hash)) throw new IOException();
                }
                PackageInfo archive = pm.getPackageArchiveInfo(candidate.getAbsolutePath(), signingFlags());
                if (archive == null || !PreviewUpdateGate.eligible(installed.packageName, code(installed),
                        installedSigner, archive.packageName, code(archive), signer(archive), version)) throw new IOException();
                File ready = candidate;
                candidate = null;
                finish(activity, button, null, ready);
            } catch (Exception ignored) {
                finish(activity, button, activity.getString(R.string.preview_update_unavailable), null);
            } finally {
                if (candidate != null) candidate.delete();
            }
        }, "BeatDrop-Preview-update").start();
    }

    private static void finish(androidx.fragment.app.FragmentActivity activity, MaterialButton button, String message, File ready) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed() || !button.isAttachedToWindow()) {
                if (ready != null) ready.delete();
                return;
            }
            button.setEnabled(true);
            if (ready == null) {
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
                return;
            }
            try {
                Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".previewupdates", ready);
                Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE)
                        .setDataAndType(uri, APK_MIME)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivity(install);
            } catch (RuntimeException ignored) {
                ready.delete();
                Toast.makeText(activity, activity.getString(R.string.preview_update_installer_unavailable), Toast.LENGTH_LONG).show();
            }
        });
    }

    private static HttpsURLConnection open(String path) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(ORIGIN + path).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        return connection;
    }

    private static String readManifest() throws IOException {
        HttpsURLConnection c = open("preview-update.json");
        try {
            if (c.getResponseCode() != 200 || c.getContentLengthLong() > META_LIMIT) throw new IOException();
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                copy(in, out, META_LIMIT);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }

    private static void download(String path, File file, long length) throws IOException {
        HttpsURLConnection c = open(path);
        try {
            if (c.getResponseCode() != 200 || (c.getContentLengthLong() >= 0 && c.getContentLengthLong() != length))
                throw new IOException();
            try (InputStream input = c.getInputStream(); OutputStream output = new FileOutputStream(file)) {
                if (copy(input, output, length) != length) throw new IOException();
            }
        } finally { c.disconnect(); }
    }

    private static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[16384];
        long size = 0;
        long deadline = android.os.SystemClock.elapsedRealtime() + 150_000;
        for (int got; (got = in.read(buffer)) != -1;) {
            if (got == 0 || (size += got) > limit || android.os.SystemClock.elapsedRealtime() > deadline)
                throw new IOException();
            out.write(buffer, 0, got);
        }
        return size;
    }

    private static long exactLong(JSONObject json, String key) throws Exception {
        Object value = json.get(key);
        if (!(value instanceof Long) && !(value instanceof Integer)) throw new IOException();
        return ((Number) value).longValue();
    }

    private static int signingFlags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    private static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static String signer(PackageInfo info) throws Exception {
        Signature[] certificates = Build.VERSION.SDK_INT >= 28 && info.signingInfo != null
                ? info.signingInfo.getApkContentsSigners() : info.signatures;
        if (certificates == null || certificates.length != 1) return "";
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(certificates[0].toByteArray());
        StringBuilder hex = new StringBuilder(64);
        for (byte b : hash) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return hex.toString();
    }

    private PreviewUpdater() {}
}
