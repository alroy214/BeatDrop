package com.alroy.beatdrop;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PreviewUpdateContract {
    static final String PACKAGE = "com.alroy.beatdrop.preview";
    static final String CERT = "5720fbe8b8c52345f1cdcf1f05425849c270e0dad5c98d23184b91329607fc7c";
    static final String RELEASE_BASE = "https://github.com/alroy214/BeatDrop/releases/download/";
    static final long MAX_APK = 128L * 1024 * 1024;
    private static final Pattern TAG = Pattern.compile("preview-([1-9][0-9]{0,8})");
    private PreviewUpdateContract() {}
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
    static String versionName(int run) { return "0.1.0-preview-" + run; }
    static String apkName(int run) { return "BeatDrop.Preview." + run + ".apk"; }
    static String url(int run, String name) {
        if (run <= 0 || !(name.equals(apkName(run)) || name.equals("SHA256SUMS")))
            throw new IllegalArgumentException("Invalid release asset");
        return RELEASE_BASE + "preview-" + run + "/" + name;
    }
    /**
     * Silent install command for a verified APK when root is granted.
     * Path is app-cache only; reject anything shell-special instead of
     * trying to escape it.
     */
    static String rootInstallCommand(String path) {
        if (path == null || !path.matches("/[A-Za-z0-9_./-]+") || path.contains("..")
                || !path.endsWith(".apk"))
            throw new IllegalArgumentException("Invalid APK path");
        return "pm install -r '" + path + "'";
    }
    static String checksum(String text, int run) {
        Matcher m = Pattern.compile("([0-9a-fA-F]{64})  " + Pattern.quote(apkName(run)) + "\\r?\\n?").matcher(text);
        if (!m.matches()) throw new IllegalArgumentException("Invalid checksum asset");
        return m.group(1).toLowerCase(Locale.ROOT);
    }
}
