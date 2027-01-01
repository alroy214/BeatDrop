package com.alroy.beatdrop;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

/** Connection-only regression; synthetic transport rejects any non-identity request. */
public final class DriveSameOwnerReconnectTest {
    private static final String EMAIL = DriveSelectedRecoveryTest.EMAIL;
    private static final byte[] DATA = DriveSelectedRecoveryTest.DATA;

    private static DriveSyncQueue.ReconnectAttempt capture(DriveSyncQueue queue,
            DriveSyncQueue.Selection selection) throws IOException {
        return queue.captureReconnect(DriveSyncQueue.confirmReconnect(selection.video()));
    }

    private static void check(boolean ok, String message) {
        DriveSelectedRecoveryTest.check(ok, message);
    }

    private static void denied(DriveSelectedRecoveryTest.Action a) throws Exception {
        DriveSelectedRecoveryTest.denied(a);
    }

    public static void main(String[] args) throws Exception {
        var disk = new DriveSelectedRecoveryTest.Disk();
        var provider = new DriveSelectedRecoveryTest.Provider();
        var queue = new DriveSyncQueue(disk);
        var clip = DriveSelectedRecoveryTest.video(41);
        var fresh = new DriveSyncQueue.FreshSelection(UUID.randomUUID(), clip);
        denied(() -> capture(queue, clip));
        check(disk.bytes == null && provider.reads == 0, "Absent queue initialized");
        var session = DriveSelectedRecoveryTest.reserve(queue,
                DriveSelectedRecoveryTest.capture(queue, fresh), provider);
        var pending = queue.materializeSelected(session, new ByteArrayInputStream(DATA));
        denied(() -> capture(queue, clip)); // active PENDING, not a reconnect-only target
        queue.disconnectOwned(clip.video());
        var paused = queue.lookupOwned(clip.video());
        check(paused.phase() == DriveSyncQueue.Phase.PAUSED, "Disconnect did not pause");
        check(paused.ongoingConsent().equals(pending.ongoingConsent()), "Consent changed");
        byte[] stopped = disk.bytes.clone();

        var wrong = new DriveSelectedRecoveryTest.Provider();
        wrong.owner = "different-owner";
        var attempt = capture(queue, clip);
        denied(() -> queue.completeReconnect(attempt, EMAIL, wrong));
        denied(() -> queue.completeReconnect(attempt, EMAIL, provider));
        check(Arrays.equals(stopped, disk.bytes), "Wrong owner changed state");

        var stale = capture(queue, clip);
        var fence = DriveSyncQueue.disconnectTap();
        fence.close();
        int reads = provider.reads;
        denied(() -> queue.completeReconnect(stale, EMAIL, provider));
        check(provider.reads == reads && Arrays.equals(stopped, disk.bytes), "Stale callback reached wire/state");

        var superseded = capture(queue, clip);
        DriveSyncQueue.confirmReconnect(clip.video());
        denied(() -> queue.completeReconnect(superseded, EMAIL, provider));
        check(provider.reads == reads, "Displaced callback reached wire");

        var mid = capture(queue, clip);
        denied(() -> queue.completeReconnect(mid, EMAIL, (method, uri, headers, body) -> {
            var response = provider.exchange(method, uri, headers, body);
            mid.cancel();
            return response;
        }));
        check(Arrays.equals(stopped, disk.bytes), "Canceled identity callback saved state");

        var lost = capture(queue, clip);
        disk.lose = true;
        denied(() -> queue.completeReconnect(lost, EMAIL, provider));
        check(Arrays.equals(stopped, disk.bytes), "Unconfirmed save changed state");

        var missing = capture(queue, clip);
        disk.bytes = null;
        reads = provider.reads;
        denied(() -> queue.completeReconnect(missing, EMAIL, provider));
        check(disk.bytes == null && provider.reads == reads, "Missing recovery initialized or reached provider");
        disk.bytes = stopped.clone();

        var restarted = new DriveSyncQueue(disk);
        var valid = capture(restarted, clip);
        reads = provider.reads;
        restarted.completeReconnect(valid, EMAIL, provider);
        check(provider.reads == reads + 1, "Reconnect was not one identity read");
        check(restarted.lookupOwned(clip.video()).equals(paused), "Job/receipt/consent changed");
        check(restarted.rememberedAccount().email().equals(EMAIL), "Exact connection missing");
        denied(() -> restarted.completeReconnect(valid, EMAIL, provider));
        var existing = capture(restarted, clip);
        byte[] connected = disk.bytes.clone();
        restarted.completeReconnect(existing, EMAIL, provider);
        check(Arrays.equals(connected, disk.bytes), "Same active connection changed epoch or jobs");

        var opportunity = new DriveSelectedOpportunity();
        denied(() -> restarted.capturePending(opportunity.opened(clip.video(), true)));
        // A new explicit retry is still necessary; no upload/session was returned.
        var retry = restarted.beginManualRetry(DriveSyncQueue.manualTap(clip.video(), true));
        var manual = restarted.reconnectManual(retry, restarted.lookupOwned(clip.video()), EMAIL, provider);
        restarted.resume(manual, clip);
        restarted.requireRunAdmission(manual, clip);

        var heldClip = DriveSelectedRecoveryTest.video(42);
        var heldFresh = new DriveSyncQueue.FreshSelection(UUID.randomUUID(), heldClip);
        DriveSelectedRecoveryTest.reserve(restarted,
                DriveSelectedRecoveryTest.capture(restarted, heldFresh), provider);
        restarted.disconnectOwned(heldClip.video());
        var heldReconnect = capture(restarted, heldClip);
        restarted.completeReconnect(heldReconnect, EMAIL, provider);
        denied(() -> restarted.lookupOwned(heldClip.video()));
        opportunity.closed();
        denied(() -> restarted.capturePending(opportunity.opened(heldClip.video(), true)));
        // Reconnect cannot release or activate the held allocation.
        denied(() -> restarted.beginManualRetry(DriveSyncQueue.manualTap(heldClip.video(), true)));

        // Different active owner preflight must not touch provider or persisted state.
        restarted.disconnect();
        restarted.connect(restarted.beginAccountSelection(), EMAIL, wrong);
        byte[] foreign = disk.bytes.clone();
        reads = provider.reads;
        denied(() -> capture(restarted, clip));
        check(provider.reads == reads && Arrays.equals(foreign, disk.bytes), "Foreign account disturbed");

        // Corrupt/opaque local state is not absence or an editable connection.
        disk.bytes = new byte[]{1, 2, 3};
        denied(() -> capture(restarted, clip));
        check(Arrays.equals(disk.bytes, new byte[]{1, 2, 3}), "Corrupt state replaced");
        System.out.println("DriveSameOwnerReconnectTest: " + DriveSelectedRecoveryTest.checks + " assertions passed");
    }
}
