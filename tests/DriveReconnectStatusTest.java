package com.alroy.beatdrop;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.UUID;

public final class DriveReconnectStatusTest {
    public static void main(String[] args) throws Exception {
        var disk = new DriveSelectedRecoveryTest.Disk();
        var q = new DriveSyncQueue(disk);
        var p = new DriveSelectedRecoveryTest.Provider();
        var clip = DriveSelectedRecoveryTest.video(51);
        var other = DriveSelectedRecoveryTest.video(52);
        check(q.localReconnectStatus(clip.video()) == DriveSyncQueue.ReconnectStatus.NONE && disk.bytes == null);
        var fresh = new DriveSyncQueue.FreshSelection(UUID.randomUUID(), clip);
        var session = DriveSelectedRecoveryTest.reserve(q, DriveSelectedRecoveryTest.capture(q, fresh), p);
        check(q.localReconnectStatus(clip.video()) == DriveSyncQueue.ReconnectStatus.HELD_REVIEW);
        check(q.localReconnectStatus(other.video()) == DriveSyncQueue.ReconnectStatus.NONE);
        q.materializeSelected(session, new ByteArrayInputStream(DriveSelectedRecoveryTest.DATA));
        check(q.localReconnectStatus(clip.video()) == DriveSyncQueue.ReconnectStatus.ACTIVE);
        q.disconnectOwned(clip.video());
        byte[] stopped = disk.bytes.clone();
        int reads = p.reads;
        check(q.localReconnectStatus(clip.video()) == DriveSyncQueue.ReconnectStatus.NEEDS_RECONNECT);
        check(Arrays.equals(stopped, disk.bytes) && p.reads == reads);
        var reconnect = q.captureReconnect(DriveSyncQueue.confirmReconnect(clip.video()));
        q.completeReconnect(reconnect, DriveSelectedRecoveryTest.EMAIL, p);
        check(q.localReconnectStatus(clip.video()) == DriveSyncQueue.ReconnectStatus.CONNECTED_PAUSED);
        var held = new DriveSyncQueue.FreshSelection(UUID.randomUUID(), other);
        DriveSelectedRecoveryTest.reserve(q, DriveSelectedRecoveryTest.capture(q, held), p);
        q.disconnectOwned(other.video());
        check(q.localReconnectStatus(other.video()) == DriveSyncQueue.ReconnectStatus.NEEDS_RECONNECT);
        q.completeReconnect(q.captureReconnect(DriveSyncQueue.confirmReconnect(other.video())),
                DriveSelectedRecoveryTest.EMAIL, p);
        check(q.localReconnectStatus(other.video()) == DriveSyncQueue.ReconnectStatus.HELD_REVIEW);
        q.disconnect();
        var foreign = new DriveSelectedRecoveryTest.Provider(); foreign.owner = "different-owner";
        q.connect(q.beginAccountSelection(), DriveSelectedRecoveryTest.EMAIL, foreign);
        check(q.localReconnectStatus(clip.video()) == DriveSyncQueue.ReconnectStatus.UNAVAILABLE);
        check(q.localReconnectStatus(other.video()) == DriveSyncQueue.ReconnectStatus.UNAVAILABLE);
        check(q.localReconnectStatus(DriveSelectedRecoveryTest.video(53).video()) == DriveSyncQueue.ReconnectStatus.NONE);
        disk.bytes = new byte[]{1, 2, 3};
        DriveSelectedRecoveryTest.denied(() -> q.localReconnectStatus(clip.video()));
        check(Arrays.equals(disk.bytes, new byte[]{1, 2, 3}));
        System.out.println("DriveReconnectStatusTest: " + DriveSelectedRecoveryTest.checks + " assertions passed");
    }
    private static void check(boolean value) { DriveSelectedRecoveryTest.check(value, "Reconnect status mismatch"); }
}
