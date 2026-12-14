package com.alroy.beatdrop;
final class DeliveryTest {
    public static void main(String[] args) {
        Delivery.Item ready = new Delivery.Item("content://media/external/video/media/1", "+1 202 555 0100",
                "https://photos.app.goo.gl/Abc", Delivery.State.READY);
        Delivery.Item pending = Delivery.begin(ready);
        expect(pending.state() == Delivery.State.REVIEW_REQUIRED);
        expect(pending.key().equals(ready.key()));
        expect(Delivery.reconcile(pending, false).equals(ready));
        expect(Delivery.reconcile(pending, true).state() == Delivery.State.USER_CONFIRMED_SENT);
        expect(Delivery.cancel(ready).state() == Delivery.State.CANCELLED);
        reject(() -> Delivery.begin(pending));
        reject(() -> Delivery.cancel(pending));
        reject(() -> Delivery.reconcile(ready, true));
    }
    private static void expect(boolean v) { if (!v) throw new AssertionError("delivery state"); }
    private static void reject(Runnable run) {
        try { run.run(); throw new AssertionError("unsafe transition accepted"); }
        catch (IllegalStateException expected) { }
    }
}
