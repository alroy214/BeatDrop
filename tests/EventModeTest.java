package com.alroy.beatdrop;
final class EventModeTest {
    public static void main(String[] args) {
        // Short tap: one video, tap again stops, from any active mode.
        expect(EventMode.next(EventMode.OFF, EventMode.Gesture.TAP) == EventMode.ONE);
        expect(EventMode.next(EventMode.ONE, EventMode.Gesture.TAP) == EventMode.OFF);
        expect(EventMode.next(EventMode.PERSISTENT, EventMode.Gesture.TAP) == EventMode.OFF);
        // Long press: persistent event, upgrading one-video, idempotent.
        expect(EventMode.next(EventMode.OFF, EventMode.Gesture.LONG_PRESS) == EventMode.PERSISTENT);
        expect(EventMode.next(EventMode.ONE, EventMode.Gesture.LONG_PRESS) == EventMode.PERSISTENT);
        expect(EventMode.next(EventMode.PERSISTENT, EventMode.Gesture.LONG_PRESS) == EventMode.PERSISTENT);
        expect(EventMode.ONE.endsAfterNextVideo());
        expect(!EventMode.PERSISTENT.endsAfterNextVideo());
        expect(!EventMode.OFF.endsAfterNextVideo());
        expect(EventMode.parse("ONE") == EventMode.ONE);
        expect(EventMode.parse(null) == EventMode.OFF);
        expect(EventMode.parse("junk") == EventMode.OFF);
        System.out.println("PASS: camera button gesture modes");
    }
    private static void expect(boolean v) { if (!v) throw new AssertionError("event mode"); }
}
