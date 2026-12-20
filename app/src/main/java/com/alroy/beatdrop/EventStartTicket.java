package com.alroy.beatdrop;

import java.util.UUID;

/** One process-local start ticket; invalidated by any ordinary event state transition. */
final class EventStartTicket {
    private int revision;
    private String token;
    private boolean inFlight;
    private long deadline;

    synchronized String issue(long now, long ttl) {
        if (inFlight || (token != null && now < deadline)) return null;
        token = UUID.randomUUID().toString();
        deadline = now + ttl;
        return token;
    }

    synchronized Integer claim(String value, long now) {
        if (value == null || !value.equals(token) || now >= deadline) return null;
        token = null;
        inFlight = true;
        return revision;
    }

    synchronized boolean current(int generation, long now) {
        return inFlight && revision == generation && now < deadline;
    }

    synchronized void abandon(int generation) {
        if (inFlight && revision == generation) invalidate();
    }

    synchronized void invalidate() { token = null; inFlight = false; revision++; }
}
