package com.alroy.beatdrop;

/**
 * Capability tiers, independent of Android UI. Every tier gets the same
 * four recipient options and the same queue; tiers only change how the
 * event service is prepared and where the delivery link comes from.
 * Normal (no root): Quick Settings tile / home-screen widget prepare the
 * service, link is a Google Drive link. Root: detection plus an explicit
 * camera restart to apply Xposed scope changes; link stays Drive.
 * Xposed: in-camera button and Google Photos link. Root is never probed
 * with a prompt until the owner taps the check in Settings, so passive
 * presence and a verified grant are different states.
 */
final class CapabilityTier {
    enum Tier { NORMAL, ROOT, XPOSED }

    /** Honest root knowledge: passive signs are not a grant. */
    enum RootState { NOT_CHECKED, NOT_FOUND, PRESENT, GRANTED, DENIED }

    enum LinkSource { DRIVE, PHOTOS }

    /** Camera apps a root restart may force-stop, after confirmation. */
    static final String[] CAMERA_PACKAGES = {
            "com.google.android.GoogleCamera", "com.google.android.apps.cameralite"};

    /** Passive root signs only; checking these never prompts. */
    static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
            "/data/adb/magisk/magisk", "/data/adb/ksu/bin/ksud"};
    static final String[] ROOT_MANAGER_PACKAGES = {
            "com.topjohnwu.magisk", "me.weishu.kernelsu"};

    private CapabilityTier() {}

    static Tier resolve(boolean moduleLoaded, RootState root) {
        if (moduleLoaded) return Tier.XPOSED;
        if (root == RootState.PRESENT || root == RootState.GRANTED
                || root == RootState.DENIED) return Tier.ROOT;
        return Tier.NORMAL;
    }

    /** Photos links need the module; every other tier uses Drive. */
    static LinkSource linkSource(Tier tier) {
        return tier == Tier.XPOSED ? LinkSource.PHOTOS : LinkSource.DRIVE;
    }

    static boolean cameraButton(Tier tier) { return tier == Tier.XPOSED; }

    /** Only a verified grant may restart the camera; presence may not. */
    static boolean canRestartCamera(RootState root) { return root == RootState.GRANTED; }

    /**
     * Tile taps cycle because the tile API has no long-press callback
     * (long-press opens app info): off -> one video -> persistent -> off.
     * The tile subtitle always names the current mode and the next tap.
     */
    static EventMode tileNext(EventMode current) {
        return switch (current) {
            case OFF -> EventMode.ONE;
            case ONE -> EventMode.PERSISTENT;
            case PERSISTENT -> EventMode.OFF;
        };
    }

    /** True only when an explicit {@code su -c id} really ran as uid 0. */
    static boolean isRootId(String output) {
        return output != null && output.trim().startsWith("uid=0(");
    }

    static RootState parseRootState(String value) {
        if (value == null) return RootState.NOT_CHECKED;
        try {
            return RootState.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return RootState.NOT_CHECKED;
        }
    }
}
