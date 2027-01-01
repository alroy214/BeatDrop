package com.alroy.beatdrop;

/** Pure foreground admission and one-shot deferred external result, no provider/timer. */
final class DriveReconnectUiLifecycle {
    enum Phase { CAPTURE, PICKER, ACCOUNT_READY, AUTHORIZE, RESOLUTION, CONSENT_READY, COMPLETE }
    private volatile boolean resumed;
    private volatile boolean closed;

    boolean foreground() { return resumed && !closed; }
    void resume() { if (!closed) resumed = true; }
    boolean pause(Phase phase) {
        resumed = false;
        return phase != null && phase != Phase.PICKER && phase != Phase.RESOLUTION && !mayDefer(phase);
    }
    void close() { closed = true; resumed = false; }
    static boolean mayDefer(Phase phase) { return phase == Phase.ACCOUNT_READY || phase == Phase.CONSENT_READY; }

    /** A single already launched external result, never a new launch on resume. Owner thread only. */
    static final class Deferred {
        private Runnable action;
        Deferred(Runnable action) { this.action = java.util.Objects.requireNonNull(action); }
        Runnable take(boolean foreground) {
            if (!foreground) return null;
            Runnable once = action;
            action = null;
            return once;
        }
        void cancel() { action = null; }
    }
}
