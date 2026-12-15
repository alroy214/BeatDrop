package com.alroy.beatdrop;

import android.content.Intent;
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
import java.util.HashSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Explicit Android share target: untrusted incoming text, no automatic association or send. */
public final class PhotosHandoffActivity extends AppCompatActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private String link;
    private TextView status;
    private ListView list;
    private List<LocalMedia.Clip> clips = List.of();

    @Override protected void onCreate(Bundle state) {
        new Appearance(this).apply(this);
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        TextView title = new TextView(this); title.setText(R.string.handoff_title); title.setTextSize(24); root.addView(title);
        status = new TextView(this); root.addView(status);
        MaterialButton cancel = new MaterialButton(this); cancel.setText(android.R.string.cancel);
        root.addView(cancel); cancel.setOnClickListener(v -> finish());
        list = new ListView(this); root.addView(list, new LinearLayout.LayoutParams(-1,0,1));
        list.setOnItemClickListener((p,v,pos,id) -> confirm(clips.get(pos)));
        setContentView(root); new Appearance(this).tint(root);
        try {
            Intent intent = getIntent();
            if (!Intent.ACTION_SEND.equals(intent.getAction()) || !"text/plain".equals(intent.getType()))
                throw new IllegalArgumentException("Unexpected share");
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            link = PhotosHandoff.link(text == null ? null : text.toString());
        } catch (RuntimeException e) { status.setText(R.string.handoff_invalid); return; }
        status.setText(R.string.library_loading);
        worker.execute(() -> {
            try {
                var selected = new HashSet<>(new MarkStore(this).load().snapshot());
                var found = new ArrayList<LocalMedia.Clip>();
                for (LocalMedia.Clip clip : LocalMedia.read(getContentResolver()))
                    found.add(clip);
                found.sort(java.util.Comparator.comparing(clip -> !selected.contains(clip.id())));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    clips = List.copyOf(found);
                    List<String> labels = new ArrayList<>();
                    for (LocalMedia.Clip clip : clips) labels.add(clip.name() == null ? clip.id() : clip.name());
                    list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
                    status.setText(clips.isEmpty() ? R.string.handoff_no_marks : R.string.handoff_choose);
                });
            } catch (RuntimeException e) { runOnUiThread(() -> { if (!isDestroyed()) status.setText(R.string.handoff_no_marks); }); }
        });
    }
    private void confirm(LocalMedia.Clip clip) {
        var numbers = PhotosHandoff.numbers(new RecipientStore(this).get(clip.id()));
        var dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(clip.name() == null ? clip.id() : clip.name())
                .setMessage(getString(R.string.handoff_confirm, link))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.handoff_save, (d,w) -> save(clip, List.of()));
        if (!numbers.isEmpty()) dialog.setNeutralButton(R.string.handoff_queue, (d,w) -> chooseNumbers(clip, numbers));
        dialog.show();
    }
    private void chooseNumbers(LocalMedia.Clip clip, List<String> numbers) {
        boolean[] checked = new boolean[numbers.size()];
        new MaterialAlertDialogBuilder(this).setTitle(R.string.handoff_select_recipients)
                .setMultiChoiceItems(numbers.toArray(new String[0]), checked, (d,i,value) -> checked[i] = value)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(R.string.queue_add, (d,w) -> {
                    List<String> selected = new ArrayList<>();
                    for (int i=0;i<checked.length;i++) if (checked[i]) selected.add(numbers.get(i));
                    if (selected.isEmpty()) { status.setText(R.string.handoff_select_recipients); return; }
                    save(clip, selected);
                }).show();
    }
    private void save(LocalMedia.Clip clip, List<String> numbers) {
        try {
            if (!VideoAttachment.isLocalVideo(clip.id())) throw new IllegalStateException("Invalid video");
            var store = new PhotosLinkStore(this);
            String prior = store.get(clip.id());
            if (!prior.isEmpty() && !prior.equals(link)) {
                new MaterialAlertDialogBuilder(this).setTitle(R.string.handoff_replace)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok, (d,w) -> persist(clip,numbers)).show();
            } else persist(clip,numbers);
        } catch (RuntimeException e) { status.setText(R.string.handoff_error); }
    }
    private void persist(LocalMedia.Clip clip, List<String> numbers) {
        try {
            new PhotosLinkStore(this).save(clip.id(),link);
            var queue = new DeliveryStore(this);
            int added = 0;
            for (String number : numbers)
                if (queue.add(new Delivery.Item(clip.id(),number,link,new MessageStore(this).render(clip.id(),link),Delivery.State.READY))) added++;
            status.setText(getString(R.string.handoff_done, added));
            list.setEnabled(false);
            if (!numbers.isEmpty()) startActivity(new Intent(this, QueueActivity.class));
        } catch (RuntimeException e) { status.setText(R.string.handoff_error); }
    }
    @Override protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
}
