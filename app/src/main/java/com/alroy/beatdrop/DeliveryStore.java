package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** Small private local queue. A failed persistence operation blocks launching. */
final class DeliveryStore {
    private final SharedPreferences prefs;

    DeliveryStore(Context context) {
        prefs = context.getSharedPreferences("delivery_queue", Context.MODE_PRIVATE);
    }

    List<DeliveryRequest.Item> read() {
        DeliveryQueueCodec.Decoded decoded;
        try {
            decoded = DeliveryQueueCodec.decode(prefs.getString("items", "[]"));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Queue data unreadable", e);
        }
        // Persist the v1 -> v2 migration immediately; if that write fails the
        // queue is unreadable rather than silently re-migrated on every read.
        if (decoded.migrated() && !decoded.items().isEmpty()) write(decoded.items());
        return decoded.items();
    }

    boolean add(DeliveryRequest.Item item) {
        List<DeliveryRequest.Item> items = new ArrayList<>(read());
        for (DeliveryRequest.Item old : items) if (old.key().equals(item.key())) return false;
        if (items.size() >= DeliveryQueueCodec.LIMIT)
            throw new IllegalStateException("Queue full");
        items.add(item);
        write(items);
        return true;
    }

    void replace(DeliveryRequest.Item expected, DeliveryRequest.Item next) {
        List<DeliveryRequest.Item> items = new ArrayList<>(read());
        int index = items.indexOf(expected);
        if (index < 0 || !expected.key().equals(next.key())
                || !expected.id().equals(next.id()))
            throw new IllegalStateException("Queue changed");
        items.set(index, next);
        write(items);
    }

    /** Bulk replace for handoff status import: one write, all-or-nothing. */
    void replaceAll(List<DeliveryRequest.Item> next) {
        read();
        write(next);
    }

    /** Edit channel/identifier in place: same id and video, no duplicate key. */
    void replaceRecipient(DeliveryRequest.Item expected, DeliveryRequest.Item next) {
        if (expected.state() == DeliveryRequest.State.REVIEW_REQUIRED
                || expected.state() == DeliveryRequest.State.AWAITING_APPROVAL
                || expected.state() == DeliveryRequest.State.SENT)
            throw new IllegalStateException("Review first");
        List<DeliveryRequest.Item> items = new ArrayList<>(read());
        int index = items.indexOf(expected);
        if (index < 0 || !expected.id().equals(next.id())
                || !expected.video().equals(next.video()))
            throw new IllegalStateException("Queue changed");
        for (int i = 0; i < items.size(); i++)
            if (i != index && items.get(i).key().equals(next.key()))
                throw new IllegalStateException("Duplicate recipient");
        items.set(index, next);
        write(items);
    }

    void remove(DeliveryRequest.Item item) {
        if (item.state() == DeliveryRequest.State.REVIEW_REQUIRED
                || item.state() == DeliveryRequest.State.AWAITING_APPROVAL)
            throw new IllegalStateException("Review first");
        List<DeliveryRequest.Item> items = new ArrayList<>(read());
        if (!items.remove(item)) throw new IllegalStateException("Queue changed");
        write(items);
    }

    private void write(List<DeliveryRequest.Item> items) {
        String encoded;
        try {
            encoded = DeliveryQueueCodec.encode(items);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Cannot save queue", e);
        }
        if (!prefs.edit().putString("items", encoded).commit())
            throw new IllegalStateException("Cannot save queue");
    }
}
