package com.alroy.beatdrop;

/**
 * Store build stub: only the Regular tier exists here, and its link
 * source is Google Drive. Enum names stay so shared switches compile;
 * the detection and privileged-command helpers of the full build are
 * not compiled into the store APK at all.
 */
final class CapabilityTier {
    enum Tier { NORMAL, ROOT, XPOSED }

    enum RootState { NOT_CHECKED, NOT_FOUND, PRESENT, GRANTED, DENIED }

    enum LinkSource { DRIVE, PHOTOS }

    private CapabilityTier() {}

    /** Store links always come from Google Drive. */
    static LinkSource linkSource(Tier tier) { return LinkSource.DRIVE; }

    /** Tile taps cycle off -> one video -> persistent -> off. */
    static EventMode tileNext(EventMode current) {
        return switch (current) {
            case OFF -> EventMode.ONE;
            case ONE -> EventMode.PERSISTENT;
            case PERSISTENT -> EventMode.OFF;
        };
    }
}
