package com.alroy.beatdrop;

import android.content.ActivityNotFoundException;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;

public final class QueueActivity extends AppCompatActivity {
    private DeliveryStore store;
    private TextView status;
    private ListView list;
    private List<Delivery.Item> items = List.of();
    @Override public void onCreate(Bundle state) {
        new Appearance(this).apply(this);
        super.onCreate(state);
        store = new DeliveryStore(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        TextView title = new TextView(this); title.setText(R.string.queue_title); title.setTextSize(26); root.addView(title);
        status = new TextView(this); root.addView(status);
        MaterialButton done = new MaterialButton(this); done.setText(R.string.settings_done); root.addView(done);
        done.setOnClickListener(v -> finish());
        list = new ListView(this); root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((p, v, position, id) -> review(items.get(position)));
        setContentView(root);
        new Appearance(this).tint(root);
    }
    @Override protected void onResume() { super.onResume(); render(); }
    private void render() {
        try {
            items = store.read();
            List<String> labels = new ArrayList<>();
            for (Delivery.Item item : items) labels.add(item.number() + "\n" + getString(label(item.state())));
            list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
            status.setText(items.isEmpty() ? R.string.queue_empty : R.string.queue_hint);
        } catch (IllegalStateException e) {
            items = List.of(); list.setAdapter(null); status.setText(R.string.queue_error);
        }
    }
    private int label(Delivery.State state) {
        return switch (state) {
            case READY -> R.string.queue_ready;
            case REVIEW_REQUIRED -> R.string.queue_review;
            case USER_CONFIRMED_SENT -> R.string.queue_sent;
            case CANCELLED -> R.string.queue_cancelled;
        };
    }
    private void review(Delivery.Item item) {
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(item.number()).setMessage(item.link() + "\n\n" + getString(label(item.state())))
                .setNegativeButton(android.R.string.cancel, null);
        switch (item.state()) {
            case READY -> dialog.setPositiveButton(R.string.whatsapp_normal, (d,w) -> launch(item, false))
                    .setNeutralButton(R.string.whatsapp_business, (d,w) -> launch(item, true))
                    .setNegativeButton(R.string.queue_cancel_item, (d,w) -> confirmCancel(item));
            case REVIEW_REQUIRED -> dialog.setPositiveButton(R.string.queue_confirm_sent, (d,w) -> reconcile(item, true))
                    .setNeutralButton(R.string.queue_confirm_not_sent, (d,w) -> reconcile(item, false));
            case USER_CONFIRMED_SENT, CANCELLED -> dialog.setPositiveButton(R.string.queue_remove, (d,w) -> confirmRemove(item));
        }
        dialog.show();
    }
    private void launch(Delivery.Item item, boolean business) {
        Delivery.Item pending = Delivery.begin(item);
        try {
            store.replace(item, pending);
        } catch (IllegalStateException e) { status.setText(R.string.queue_error); return; }
        try { startActivity(WhatsAppAdapter.draft(item.number(), item.link(), business)); }
        catch (ActivityNotFoundException | SecurityException e) {
            try { store.replace(pending, Delivery.reconcile(pending, false)); }
            catch (IllegalStateException ignored) { /* Keep review-required if persistence fails. */ }
            render(); status.setText(R.string.whatsapp_unavailable);
        }
    }
    private void reconcile(Delivery.Item item, boolean sent) {
        new MaterialAlertDialogBuilder(this).setTitle(sent ? R.string.queue_confirm_sent : R.string.queue_confirm_not_sent)
                .setMessage(R.string.queue_reconcile_confirmation).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> change(item, Delivery.reconcile(item, sent))).show();
    }
    private void change(Delivery.Item item, Delivery.Item next) {
        try { store.replace(item, next); render(); }
        catch (IllegalStateException e) { status.setText(R.string.queue_error); }
    }
    private void confirmCancel(Delivery.Item item) {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.queue_cancel_item)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> change(item, Delivery.cancel(item))).show();
    }
    private void confirmRemove(Delivery.Item item) {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.queue_remove)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> {
                    try { store.remove(item); render(); }
                    catch (IllegalStateException e) { status.setText(R.string.queue_error); }
                }).show();
    }
}
