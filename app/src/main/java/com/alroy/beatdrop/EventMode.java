package com.alroy.beatdrop;

/**
 * Camera-button event modes and gestures, independent of Android UI.
 * Short tap toggles one-video mode (active until the next video ends,
 * tap again stops). Long press starts a persistent event. There is no
 * double tap and no enrollment or prerequisite gate.
 */
enum EventMode {
    OFF, ONE, PERSISTENT;

    enum Gesture { TAP, LONG_PRESS }

    static EventMode next(EventMode current, Gesture gesture) {
        if (gesture == Gesture.LONG_PRESS) return PERSISTENT;
        return current == OFF ? ONE : OFF;
    }

    static EventMode parse(String value) {
        if (value == null) return OFF;
        try {
            return valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return OFF;
        }
    }

    /** One-video mode ends by itself when the next finished video lands. */
    boolean endsAfterNextVideo() { return this == ONE; }
}
