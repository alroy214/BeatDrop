package com.alroy.beatdrop;

import android.content.ActivityNotFoundException;
import android.os.Bundle;
import android.view.View;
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
    private MaterialButton retry;
    private ListView list;
    private List<Delivery.Item> items = List.of();
    @Override public void onCreate(Bundle state) {
        new Appearance(this).apply(this);
        super.onCreate(state);
        store = new DeliveryStore(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this); title.setText(R.string.queue_title); MaterialUi.header(title); root.addView(title);
        LinearLayout summary=MaterialUi.section(root,0);
        status = new TextView(this); MaterialUi.secondary(status); summary.addView(status);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        retry = new MaterialButton(this);
        retry.setText(R.string.queue_retry_read);
        retry.setVisibility(View.GONE);
        retry.setOnClickListener(v -> render());
        summary.addView(retry);
        MaterialButton done = new MaterialButton(this); done.setText(R.string.settings_done); root.addView(done);
        done.setOnClickListener(v -> finish());
        list = new ListView(this); list.setDivider(null); list.setDividerHeight(MaterialUi.dp(this,8)); root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((p, v, position, id) -> review(items.get(position)));
        BeatDropNavigation.showSecondary(this,root,BeatDropNavigation.QUEUE);
        new Appearance(this).tint(root);
    }
    @Override protected void onResume() { super.onResume(); render(); }
    private void render() {
        int firstVisible = list.getFirstVisiblePosition();
        View top = list.getChildAt(0);
        String anchor = top != null && firstVisible >= 0 && firstVisible < items.size() ? items.get(firstVisible).key() : null;
        int offset = top == null ? 0 : top.getTop();
        try {
            items = store.read();
            List<String> labels = new ArrayList<>();
            for (Delivery.Item item : items) labels.add(item.number() + "\n" + getString(label(item.state())));
            list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,labels) {
                @Override public android.view.View getView(int position,android.view.View convert,android.view.ViewGroup parent) {
                    com.google.android.material.card.MaterialCardView card=MaterialUi.card(QueueActivity.this);
                    TextView text=new TextView(QueueActivity.this); text.setText(getItem(position));
                    text.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
                    int p=MaterialUi.dp(QueueActivity.this,16); text.setPadding(p,p,p,p);
                    card.addView(text); card.setClickable(false); card.setFocusable(false);
                    return card;
                }
            });
            if (anchor != null && !items.isEmpty()) {
                int position = Math.min(firstVisible, items.size() - 1);
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i).key().equals(anchor)) { position = i; break; }
                }
                list.setSelectionFromTop(position, offset);
            }
            status.setText(items.isEmpty() ? R.string.queue_empty : R.string.queue_hint);
            retry.setVisibility(View.GONE);
        } catch (IllegalStateException e) {
            showQueueError();
        }
    }
    private void showQueueError() {
        items = List.of();
        list.setAdapter(null);
        status.setText(R.string.queue_error);
        retry.setVisibility(View.VISIBLE);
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
                .setTitle(item.number()).setMessage(item.message() + "\n\n" + getString(label(item.state())))
                .setNegativeButton(android.R.string.cancel, null);
        switch (item.state()) {
            case READY -> dialog.setPositiveButton(R.string.whatsapp_normal, (d,w) -> chooseLaunch(item, false))
                    .setNeutralButton(R.string.whatsapp_business, (d,w) -> chooseLaunch(item, true))
                    .setNegativeButton(R.string.queue_cancel_item, (d,w) -> confirmCancel(item));
            case REVIEW_REQUIRED -> dialog.setPositiveButton(R.string.queue_confirm_sent, (d,w) -> reconcile(item, true))
                    .setNeutralButton(R.string.queue_confirm_not_sent, (d,w) -> reconcile(item, false));
            case USER_CONFIRMED_SENT, CANCELLED -> dialog.setPositiveButton(R.string.queue_remove, (d,w) -> confirmRemove(item));
        }
        dialog.show();
    }
    private void chooseLaunch(Delivery.Item item, boolean business) {
        if (!XposedStatus.isModuleLoaded()) { launch(item,business,false); return; }
        new MaterialAlertDialogBuilder(this).setTitle(R.string.xposed_send)
                .setMessage(getString(R.string.xposed_send_confirmation,item.number(),item.message()))
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton(R.string.xposed_manual_draft,(d,w) -> launch(item,business,false))
                .setPositiveButton(R.string.xposed_send,(d,w) -> launch(item,business,true)).show();
    }
    private void launch(Delivery.Item item, boolean business, boolean automatic) {
        Delivery.Item pending = Delivery.begin(item);
        try {
            store.replace(item, pending);
        } catch (IllegalStateException e) { showQueueError(); return; }
        try {
            android.content.Intent i = WhatsAppAdapter.draft(item.number(),item.link(),item.message(),business);
            if (automatic) {
                i.putExtra(XposedProviderActions.OP,XposedProviderActions.SEND)
                        .putExtra(XposedProviderActions.NUMBER,item.number())
                        .putExtra(XposedProviderActions.LINK,item.link())
                        .putExtra(XposedProviderActions.MESSAGE,item.message());
                startActivityForResult(i,XposedProviderActions.WHATSAPP_REQUEST);
            } else startActivity(i);
        }
        catch (ActivityNotFoundException | SecurityException e) {
            try { store.replace(pending, Delivery.reconcile(pending, false)); }
            catch (IllegalStateException ignored) { showQueueError(); return; }
            render();
            if (retry.getVisibility() != View.VISIBLE) status.setText(R.string.whatsapp_unavailable);
        }
    }
    @Override protected void onActivityResult(int request,int result,android.content.Intent data) {
        super.onActivityResult(request,result,data);
        if (request == XposedProviderActions.WHATSAPP_REQUEST)
            android.widget.Toast.makeText(this,result == RESULT_FIRST_USER ? R.string.xposed_send_attempted
                    : R.string.xposed_action_unavailable,android.widget.Toast.LENGTH_LONG).show();
    }
    private void reconcile(Delivery.Item item, boolean sent) {
        new MaterialAlertDialogBuilder(this).setTitle(sent ? R.string.queue_confirm_sent : R.string.queue_confirm_not_sent)
                .setMessage(R.string.queue_reconcile_confirmation).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> change(item, Delivery.reconcile(item, sent))).show();
    }
    private void change(Delivery.Item item, Delivery.Item next) {
        try { store.replace(item, next); render(); }
        catch (IllegalStateException e) { showQueueError(); }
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
                    catch (IllegalStateException e) { showQueueError(); }
                }).show();
    }
}
