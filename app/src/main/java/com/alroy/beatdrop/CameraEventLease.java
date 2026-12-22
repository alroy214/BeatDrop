package com.alroy.beatdrop;

/** One short-lived, one-use app-owned action authorization. No media or account data. */
final class CameraEventLease<T> {
    private static final long MAX_AGE = 10_000;
    static boolean allowedCaller(String expectedPackage, String caller, int uid, int enrolledUid,
            int ownerUid, boolean consent, String[] uidPackages) {
        return consent && expectedPackage != null && expectedPackage.equals(caller)
                && uid == enrolledUid && uid != ownerUid && uidPackages != null
                && uidPackages.length == 1 && expectedPackage.equals(uidPackages[0]);
    }
    static boolean ownsStop(String requested, String current, String cameraOwned, boolean active) {
        return active && requested != null && requested.equals(current) && requested.equals(cameraOwned);
    }
    private String id;
    private String enrollment;
    private long issued;
    private T payload;
    synchronized boolean available(long now) {
        return id == null || now >= issued && now - issued >= MAX_AGE;
    }
    synchronized boolean issue(String token, String consent, long now, T value) {
        if (token == null || consent == null || value == null || now < 0) return false;
        if (!available(now)) return false;
        id = token; enrollment = consent; issued = now; payload = value;
        return true;
    }
    synchronized T claim(String token, String consent, long now) {
        if (id == null || !id.equals(token)) return null;
        T value = payload;
        boolean valid = consent != null && consent.equals(enrollment)
                && now >= issued && now - issued < MAX_AGE;
        clear();
        return valid ? value : null;
    }
    synchronized void clear() { id = enrollment = null; payload = null; issued = 0; }
}
