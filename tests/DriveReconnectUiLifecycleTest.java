package com.alroy.beatdrop;

import com.alroy.beatdrop.DriveReconnectUiLifecycle.Phase;

public final class DriveReconnectUiLifecycleTest {
    private static int checks;
    private static void check(boolean value) { if (!value) throw new AssertionError("Lifecycle gate"); checks++; }
    public static void main(String[] args) {
        var gate = new DriveReconnectUiLifecycle();
        check(!gate.foreground());
        gate.resume(); check(gate.foreground());
        check(gate.pause(Phase.CAPTURE) && !gate.foreground());
        gate.resume(); check(!gate.pause(Phase.PICKER) && !gate.foreground());
        int[] deliveries = {0};
        var picker = new DriveReconnectUiLifecycle.Deferred(() -> deliveries[0]++);
        check(picker.take(gate.foreground()) == null && deliveries[0] == 0);
        check(!gate.pause(Phase.ACCOUNT_READY));
        gate.resume(); picker.take(gate.foreground()).run();
        check(deliveries[0] == 1 && picker.take(gate.foreground()) == null);
        check(gate.pause(Phase.AUTHORIZE) && !gate.foreground());
        gate.resume(); check(!gate.pause(Phase.RESOLUTION));
        var resolution = new DriveReconnectUiLifecycle.Deferred(() -> deliveries[0]++);
        check(resolution.take(gate.foreground()) == null);
        check(!gate.pause(Phase.CONSENT_READY));
        gate.resume(); resolution.take(gate.foreground()).run();
        check(deliveries[0] == 2 && resolution.take(gate.foreground()) == null);
        check(gate.pause(Phase.COMPLETE) && !gate.foreground());
        var canceled = new DriveReconnectUiLifecycle.Deferred(() -> deliveries[0]++);
        canceled.cancel(); gate.resume();
        check(canceled.take(gate.foreground()) == null && deliveries[0] == 2);
        gate.close(); gate.resume(); check(!gate.foreground());
        check(!DriveReconnectUiLifecycle.mayDefer(Phase.AUTHORIZE));
        check(!DriveReconnectUiLifecycle.mayDefer(Phase.COMPLETE));
        System.out.println("DriveReconnectUiLifecycleTest: " + checks + " assertions passed");
    }
}
