package com.alroy.beatdrop;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PreviewUpdateContract {
    static final String PACKAGE = "com.alroy.beatdrop.preview";
    static final String CERT = "5720fbe8b8c52345f1cdcf1f05425849c270e0dad5c98d23184b91329607fc7c";
    static final String RELEASE_BASE = "https://github.com/alroy214/BeatDrop/releases/download/";
    static final String MANIFEST_URL = RELEASE_BASE + "preview-channel/preview-update.json";
    static final long MAX_APK = 128L * 1024 * 1024;
    private static final Pattern TAG = Pattern.compile("preview-([1-9][0-9]{0,8})");
    private PreviewUpdateContract() {}

    // Rolling channel manifest published by CI beside the immutable
    // preview-<run> releases. It lets the updater discover the latest
    // Preview without the unauthenticated GitHub API, whose per-IP rate
    // limit made update checks report unavailable.
    static final class Manifest {
        final long run;
        final long size;
        final String digest;

        Manifest(long run, long size, String digest) {
            this.run = run;
            this.size = size;
            this.digest = digest;
        }
    }

    private static final Pattern MANIFEST = Pattern.compile(
            "[{]\"run\":([1-9][0-9]{0,8}),\"size\":([1-9][0-9]*),\"sha256\":\"([0-9a-f]{64})\"[}]");

    static Manifest manifest(String text) {
        Matcher m = text == null ? null : MANIFEST.matcher(text.trim());
        if (m == null || !m.matches()) throw new IllegalArgumentException("manifest");
        long size = Long.parseLong(m.group(2));
        if (size > MAX_APK) throw new IllegalArgumentException("manifest size");
        return new Manifest(Long.parseLong(m.group(1)), size, m.group(3));
    }
    // Only ordinary application UIDs in the primary Android user; profile/secondary
    // users use the normal installer, and the fixed supervisor rechecks user 0.
    // Release variants may omit the setup-only CapabilityTier helper.
    static boolean isRootId(String output) {
        return output != null && output.trim().startsWith("uid=0(");
    }
    static boolean ownerUserUid(int uid) { return uid >= 10000 && uid <= 19999; }
    // Routing hint, never authorization. Respect a recorded denial unless a current
    // capability is already explicitly established; the manager checks every new session.
    static boolean rootInstallHint(boolean live, boolean previouslyGranted,
            boolean previouslyDenied, boolean visibleSu) {
        return live || (!previouslyDenied && (previouslyGranted || visibleSu));
    }
    static boolean usableRootGrant(boolean live, boolean foreground, boolean consumed, long now, long expiry) {
        return live && foreground && !consumed && now < expiry;
    }
    // Compare the entire durable attempt, not only target version/digest; an
    // explicit later attempt of the same APK has its own distinct local nonce.
    static boolean sameRootAttempt(java.util.Map<String,?> before, java.util.Map<String,?> current) {
        return before != null && current != null && before.get("attempt") instanceof String nonce
                && nonce.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
                && before.equals(current);
    }
    enum RootReadback { PENDING, VERIFIED, SUPERSEDED, FAILED }
    static RootReadback rootReadback(boolean official, boolean retainedIdentity, long observedVersion,
            long targetVersion, boolean exactTarget, boolean exactOld, boolean terminalFailure) {
        if (!official || !retainedIdentity || targetVersion <= 100000 || observedVersion <= 0)
            return RootReadback.PENDING;
        if (observedVersion == targetVersion && exactTarget) return RootReadback.VERIFIED;
        if (observedVersion > targetVersion) return RootReadback.SUPERSEDED;
        if (observedVersion < targetVersion && exactOld && terminalFailure) return RootReadback.FAILED;
        return RootReadback.PENDING;
    }
    static boolean rootInstallScalars(long size, String digest, long targetVersion) {
        return size > 0 && size <= MAX_APK && digest != null && digest.matches("[0-9a-f]{64}")
                && targetVersion > 100000 && targetVersion <= 2100000000L;
    }
    static boolean shouldCheckAutomatically(boolean foreground, boolean optedIn,
            boolean notificationsAllowed, boolean channelEnabled, boolean validatedNetwork) {
        return foreground && optedIn && notificationsAllowed && channelEnabled && validatedNetwork;
    }
    static boolean opensAutomaticWindow(boolean previous, boolean eligible) {
        return !previous && eligible;
    }
    static int run(String tag) {
        Matcher m = TAG.matcher(tag);
        if (!m.matches()) return -1;
        int run = Integer.parseInt(m.group(1));
        return run <= 2_100_000_000 - 100000 ? run : -1;
    }
    static long version(int run) { return 100000L + run; }
    static boolean needsPreviewOffer(int run, long installed) { return run > 0 && version(run) > installed; }
    static boolean continueAfterFailedRootReadback(boolean explicit, boolean failed, boolean pending) {
        return explicit && failed && !pending;
    }
    static boolean isCheckConnectionFailure(String reason) {
        return "DNS".equals(reason) || "TIMEOUT".equals(reason) || "CONNECTION".equals(reason);
    }
    static String versionName(int run) { return "0.1.0-preview-" + run; }
    static String apkName(int run) { return "BeatDrop.Preview." + run + ".apk"; }
    static String url(int run, String name) {
        if (run <= 0 || !(name.equals(apkName(run)) || name.equals("SHA256SUMS")))
            throw new IllegalArgumentException("Invalid release asset");
        return RELEASE_BASE + "preview-" + run + "/" + name;
    }
    static String checksum(String text, int run) {
        Matcher m = Pattern.compile("([0-9a-fA-F]{64})  " + Pattern.quote(apkName(run)) + "\\r?\\n?").matcher(text);
        if (!m.matches()) throw new IllegalArgumentException("Invalid checksum asset");
        return m.group(1).toLowerCase(Locale.ROOT);
    }
}
