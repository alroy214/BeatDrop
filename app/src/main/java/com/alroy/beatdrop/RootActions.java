package com.alroy.beatdrop;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * The only place BeatDrop runs su, and only from an explicit owner tap in
 * Settings after an explanation: verify root ({@code su -c id}) or, with a
 * verified grant and a second confirmation, force-stop the camera apps so
 * changed Xposed scope settings apply on next camera launch. Nothing here
 * runs at startup, on a timer, or from the normal flow.
 */
final class RootActions {
    interface Callback { void onResult(boolean ok, int detail); }

    private static final long TIMEOUT_SECONDS = 20;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private RootActions() {}

    /** Explicit check: may show the root manager's grant prompt. */
    static void checkRoot(Context context, Callback callback) {
        Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            String output = runSu("id");
            CapabilityTier.RootState state;
            if (CapabilityTier.isRootId(output)) state = CapabilityTier.RootState.GRANTED;
            else if (output == null && !TierDetector.passiveRootSigns(app))
                state = CapabilityTier.RootState.NOT_FOUND;
            else state = CapabilityTier.RootState.DENIED;
            TierDetector.recordRootState(app, state);
            boolean granted = state == CapabilityTier.RootState.GRANTED;
            MAIN.post(() -> callback.onResult(granted, state.ordinal()));
        });
    }

    /** Force-stop installed camera apps; detail is how many were stopped. */
    static void restartCameras(Context context, Callback callback) {
        Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            int stopped = 0;
            for (String pkg : CapabilityTier.CAMERA_PACKAGES) {
                if (!installed(app, pkg)) continue;
                if (runSu("am force-stop " + pkg) != null) stopped++;
            }
            int detail = stopped;
            MAIN.post(() -> callback.onResult(detail > 0, detail));
        });
    }

    /**
     * Silent install of an already verified Preview APK (checksum, signer
     * and version checked by the updater before this is called). Only when
     * root was previously granted; the grant prompt is never triggered
     * silently from here because callers gate on the recorded grant.
     */
    static void installApk(java.io.File apk, Callback callback) {
        WORKER.execute(() -> {
            boolean ok = false;
            try {
                String output = runSu(PreviewUpdateContract.rootInstallCommand(
                        apk.getAbsolutePath()), 120);
                ok = output != null && output.contains("Success");
            } catch (RuntimeException invalid) {
                ok = false;
            }
            boolean result = ok;
            MAIN.post(() -> callback.onResult(result, result ? 1 : 0));
        });
    }

    private static boolean installed(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException | SecurityException absent) {
            return false;
        }
    }

    /** Returns stdout on exit 0, null on any failure, denial or timeout. */
    private static String runSu(String command) { return runSu(command, TIMEOUT_SECONDS); }

    private static String runSu(String command, long timeoutSeconds) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            process.getOutputStream().close();
            // Output is tiny (id, or nothing); wait first so a grant prompt
            // the owner ignores times out instead of blocking the reader.
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) output.append(line).append('\n');
            }
            return process.exitValue() == 0 ? output.toString() : null;
        } catch (Exception failure) {
            if (process != null) process.destroyForcibly();
            return null;
        }
    }
}
