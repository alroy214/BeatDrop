package com.alroy.beatdrop;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Small private local queue. A failed persistence operation blocks launching. */
final class DeliveryStore {
    private static final int LIMIT = 500;
    private final SharedPreferences prefs;
    DeliveryStore(Context context) {
        prefs = context.getSharedPreferences("delivery_queue", Context.MODE_PRIVATE);
    }
    List<Delivery.Item> read() {
        synchronized(DeliveryStore.class) {
        try {
            JSONArray json = new JSONArray(prefs.getString("items", "[]"));
            List<Delivery.Item> items = new ArrayList<>();
            for (int i = 0; i < json.length(); i++) {
                JSONObject row = json.getJSONObject(i);
                items.add(new Delivery.Item(row.getString("video"), row.getString("number"),
                        row.getString("link"), row.optString("message", row.getString("link")), Delivery.State.valueOf(row.getString("state"))));
            }
            return items;
        } catch (JSONException | IllegalArgumentException e) {
            throw new IllegalStateException("Queue data unreadable", e);
        }
        }
    }
    boolean add(Delivery.Item item) {
        synchronized(DeliveryStore.class) {
        List<Delivery.Item> items = read();
        for (Delivery.Item old : items) if (old.key().equals(item.key())) return false;
        if (items.size() >= LIMIT) throw new IllegalStateException("Queue full");
        items.add(item); write(items); return true;
        }
    }
    void replace(Delivery.Item expected, Delivery.Item next) {
        synchronized(DeliveryStore.class) {
        List<Delivery.Item> items = read();
        int index = items.indexOf(expected);
        if (index < 0 || !expected.key().equals(next.key())) throw new IllegalStateException("Queue changed");
        items.set(index, next); write(items);
        }
    }
    void remove(Delivery.Item item) {
        synchronized(DeliveryStore.class) {
        if (item.state() == Delivery.State.REVIEW_REQUIRED) throw new IllegalStateException("Review first");
        List<Delivery.Item> items = read();
        if (!items.remove(item)) throw new IllegalStateException("Queue changed");
        write(items);
        }
    }
    private void write(List<Delivery.Item> items) {
        JSONArray json = new JSONArray();
        try {
            for (Delivery.Item item : items) {
                JSONObject row = new JSONObject();
                row.put("video", item.video()); row.put("number", item.number());
                row.put("link", item.link()); row.put("message", item.message()); row.put("state", item.state().name());
                json.put(row);
            }
        } catch (JSONException e) { throw new IllegalStateException("Cannot save queue", e); }
        if (!prefs.edit().putString("items", json.toString()).commit())
            throw new IllegalStateException("Cannot save queue");
    }
}
