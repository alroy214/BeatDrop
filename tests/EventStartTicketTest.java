package com.alroy.beatdrop;

public final class EventStartTicketTest {
    static void check(boolean yes) { if (!yes) throw new AssertionError(); }
    public static void main(String[] args) {
        EventStartTicket gate = new EventStartTicket();
        String first = gate.issue(100, 10);
        check(first != null && gate.issue(101, 10) == null);
        check(gate.claim(null, 102) == null && gate.claim("unknown", 102) == null);
        check(gate.claim(first, 110) == null);
        String second = gate.issue(110, 10);
        check(!first.equals(second) && gate.claim(first, 111) == null);
        Integer revision = gate.claim(second, 111);
        check(revision != null && gate.current(revision, 112));
        check(gate.claim(second, 112) == null && gate.issue(112, 10) == null);
        check(!gate.current(revision, 120));
        gate.abandon(revision + 1);
        check(gate.current(revision, 112));
        gate.abandon(revision);
        check(!gate.current(revision, 112));
        String third = gate.issue(112, 10);
        gate.invalidate();
        check(gate.claim(third, 113) == null);
        System.out.println("PASS: one outstanding ticket, expiry, stale/replayed claim rejection and invalidation");
    }
}
