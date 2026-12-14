package com.alroy.beatdrop;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Offline local library. A mark is not a send instruction. */
public class MainActivity extends AppCompatActivity {
    private static final int VIDEO_PERMISSION = 21;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private List<LocalMedia.Clip> clips = List.of();
    private VideoSelection selection;
    private MarkStore marks;
    private ListView list;
    private TextView status;
    private Button share, clear, refresh;
    private boolean busy;
    private boolean permissionAsked;
    private int generation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        marks = new MarkStore(this);
        selection = marks.load();
        permissionAsked = state != null && state.getBoolean("asked");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            }
            return insets;
        });
        TextView title = new TextView(this);
        title.setText(R.string.library_title); title.setTextSize(26); root.addView(title);
        TextView hint = new TextView(this);
        hint.setText(R.string.library_hint); root.addView(hint);
        share = button(root, R.string.share_marked, this::confirmShare);
        clear = button(root, R.string.clear_marks, this::confirmClear);
        refresh = button(root, R.string.refresh_library, this::requestOrRefresh);
        button(root, R.string.open_backlog, () -> startActivity(new Intent(this, BacklogActivity.class)));
        status = new TextView(this); root.addView(status);
        list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((parent, view, position, id) -> {
            selection.setMarked(clips.get(position).id(), list.isItemChecked(position));
            marks.save(selection); updateStatus();
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            play(clips.get(position).id()); return true;
        });
        setContentView(root);
        updateStatus();
    }
    private Button button(LinearLayout root, int label, Runnable action) {
        Button button = new MaterialButton(this);
        button.setText(label); root.addView(button);
        button.setOnClickListener(v -> action.run()); return button;
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out); out.putBoolean("asked", permissionAsked);
    }
    @Override protected void onResume() {
        super.onResume();
        selection = marks.load();
        if (!busy) refreshLibrary();
    }
    private boolean hasAccess() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
                || (Build.VERSION.SDK_INT >= 34 && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                == PackageManager.PERMISSION_GRANTED);
    }
    private void requestOrRefresh() {
        if (hasAccess() && !(Build.VERSION.SDK_INT >= 34
                && checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED)) {
            refreshLibrary(); return;
        }
        permissionAsked = true;
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        requestPermissions(Build.VERSION.SDK_INT >= 34
                ? new String[]{permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
                : new String[]{permission}, VIDEO_PERMISSION);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == VIDEO_PERMISSION) refreshLibrary();
    }
    private void refreshLibrary() {
        int request = ++generation;
        if (!hasAccess()) {
            clips = List.of(); busy = false; renderRows(); updateStatus(); return;
        }
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                List<LocalMedia.Clip> loaded = LocalMedia.read(getContentResolver());
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    clips = loaded; busy = false; renderRows(); updateStatus();
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    clips = List.of(); busy = false; renderRows(); updateStatus();
                    status.setText(R.string.library_failed);
                });
            }
        });
    }
    private void renderRows() {
        ArrayList<String> labels = new ArrayList<>();
        DateTimeFormatter format = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm").withZone(ZoneId.systemDefault());
        for (LocalMedia.Clip clip : clips) {
            String name = clip.name() == null || clip.name().isBlank() ? getString(R.string.unnamed_video) : clip.name();
            String date = clip.recordedMillis() > 0 ? format.format(Instant.ofEpochMilli(clip.recordedMillis())) : getString(R.string.unknown_date);
            labels.add(getString(R.string.library_row, name, date, Math.max(0, clip.durationMillis() / 1000)));
        }
        list.clearChoices();
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_multiple_choice, labels));
        for (int i = 0; i < clips.size(); i++) list.setItemChecked(i, selection.contains(clips.get(i).id()));
    }
    private Set<String> available() {
        Set<String> ids = new HashSet<>();
        for (LocalMedia.Clip clip : clips) ids.add(clip.id());
        return ids;
    }
    private void updateStatus() {
        int count = selection.snapshot().size();
        int unavailable = 0;
        Set<String> visible = available();
        for (String id : selection.snapshot()) if (!visible.contains(id)) unavailable++;
        share.setEnabled(!busy && count > 0 && unavailable == 0 && hasAccess());
        clear.setEnabled(!busy && count > 0); refresh.setEnabled(!busy);
        list.setEnabled(!busy);
        if (busy) status.setText(R.string.library_loading);
        else if (!hasAccess()) status.setText(R.string.library_permission);
        else status.setText(getString(R.string.library_summary, clips.size(), count, unavailable));
    }
    private void confirmClear() {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.clear_marks)
                .setMessage(R.string.clear_marks_message).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_marks, (d, w) -> {
                    selection.clear(); marks.save(selection); renderRows(); updateStatus();
                }).show();
    }
    private void confirmShare() {
        List<String> ids = selection.snapshot();
        if (ids.isEmpty() || !selection.allAvailable(available()) || !hasAccess()) return;
        new MaterialAlertDialogBuilder(this).setTitle(R.string.share_marked)
                .setMessage(getString(R.string.share_marked_message, ids.size()))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.share_video, (d, w) -> openShare(ids)).show();
    }
    private void openShare(List<String> ids) {
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                LocalMedia.verifyReadable(getContentResolver(), ids);
                Intent send = LocalShare.intent(ids, getString(R.string.share_marked));
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false; updateStatus();
                    try {
                        startActivity(Intent.createChooser(send, getString(R.string.share_marked)));
                        status.setText(R.string.share_opened);
                    } catch (ActivityNotFoundException e) { status.setText(R.string.no_share_app); }
                    catch (SecurityException e) { status.setText(R.string.video_unavailable); }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false; updateStatus(); status.setText(R.string.video_unavailable);
                });
            }
        });
    }
    private void play(String id) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(id), "video/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) { status.setText(R.string.no_player); }
        catch (SecurityException e) { status.setText(R.string.video_unavailable); }
    }
    @Override protected void onDestroy() { generation++; worker.shutdownNow(); super.onDestroy(); }
}
