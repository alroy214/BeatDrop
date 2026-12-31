package com.alroy.beatdrop;

import java.io.IOException;

/** Serialize legacy routing/cleanup against selected-video admission. This is not
 * the provider admission gate: disconnect remains independently available. */
final class DriveSyncOwnership {
    static final Object LOCK = new Object();
    private DriveSyncOwnership() {}

    @FunctionalInterface interface Legacy<T> { T run() throws IOException; }
    @FunctionalInterface interface Admitted<T> { T run(DriveSyncQueue.Job job) throws IOException; }

    static <T> T route(DriveSyncQueue queue, String video, Legacy<T> legacy, Admitted<T> admitted)
            throws IOException {
        synchronized (LOCK) {
            DriveSyncQueue.Job job = queue.lookupOwned(video);
            return job == null ? legacy.run() : admitted.run(job);
        }
    }

    /** No implicit release/eviction, even for disconnected or completed jobs. */
    static boolean cleanup(DriveSyncQueue queue, String video, Legacy<Boolean> remove) throws IOException {
        return route(queue, video, remove, ignored -> false);
    }
}
