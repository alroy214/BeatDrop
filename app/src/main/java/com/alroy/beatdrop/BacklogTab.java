package com.alroy.beatdrop;

import android.Manifest;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.button.MaterialButton;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.util.Size;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class BacklogTab extends androidx.fragment.app.Fragment {
    private static final int PICK = 10, PERMISSION = 11;
    private static final int MAX_CHAT_BYTES = 20 * 1024 * 1024;
    private static final int THUMBNAIL_LIMIT = 12, BATCH_LIMIT = 12;
    private static final DateTimeFormatter CLIP_TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbnailWorker = Executors.newSingleThreadExecutor();
    private CancellationSignal thumbnailRequest;
    private TextView status;
    private LinearLayout results;
    private Button batchReview;
    private final Map<String, String> batch = new LinkedHashMap<>();
    private CheckBox dayFirst;
    private MaterialButton formatButton, zoneButton, windowButton;
    private EditText minutes, zone;
    private String imported;
    private final Backlog.LatestOperation operation = new Backlog.LatestOperation();
    private boolean reading;
    private boolean matchingContextActive;
    private long shareForegroundGeneration;
    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater,
            android.view.ViewGroup container, Bundle state) {
        ScrollView scroll = new ScrollView(requireActivity());
        LinearLayout root = new LinearLayout(requireActivity()); root.setOrientation(LinearLayout.VERTICAL);
        // Embedded in Queue, the host owns title, padding and insets.
        boolean embedded = getParentFragment() != null;
        int pad = embedded ? 0 : MaterialUi.dp(requireContext(), 16);
        root.setPaddingRelative(pad,pad,pad,pad); scroll.addView(root);
        new Appearance(requireActivity()).tint(root);
        if (!embedded) root.setOnApplyWindowInsetsListener((v,insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                v.setPadding(pad + bars.left,pad + bars.top,pad + bars.right,pad + bars.bottom);
            }
            return insets;
        });
        if (!embedded) {
            MaterialUi.pageHeader(root, R.string.backlog_title);
        }
        TextView description = new TextView(requireActivity()); description.setText(R.string.description); root.addView(description); description.setPaddingRelative(0,MaterialUi.dp(requireContext(),8),0,MaterialUi.dp(requireContext(),16)); MaterialUi.secondary(description);
        LinearLayout input=root;
        // Import / Paste / Explain: one equal row, same height.
        LinearLayout topRow = new LinearLayout(requireActivity());
        input.addView(topRow);
        Button load = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        load.setText(R.string.backlog_import_short); load.setAllCaps(false);
        load.setOnClickListener(v -> { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE); startActivityForResult(i,PICK); });
        Button paste = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        paste.setText(R.string.backlog_paste_short); paste.setAllCaps(false);
        paste.setOnClickListener(v -> openPasteDialog());
        Button explain = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        explain.setText(R.string.backlog_help); explain.setAllCaps(false);
        explain.setOnClickListener(v -> showBacklogHelp());
        for (Button b : new Button[]{load, paste, explain}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, MaterialUi.dp(requireContext(), 52), 1);
            if (topRow.getChildCount() > 0)
                params.setMarginStart(MaterialUi.dp(requireContext(), 8));
            topRow.addView(b, params);
        }
        // Scrolling list pickers, one aligned row each: label + value.
        dayFirst = new CheckBox(requireActivity());
        MaterialUi.body(dayFirst);
        dayFirst.setChecked(true);
        dayFirst.setVisibility(android.view.View.GONE);
        zone = new EditText(requireActivity()); zone.setSingleLine(true);
        zone.setText(ZoneId.systemDefault().getId());
        zone.setVisibility(android.view.View.GONE);
        minutes = new EditText(requireActivity()); minutes.setSingleLine(true);
        minutes.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        minutes.setText("15");
        minutes.setVisibility(android.view.View.GONE);
        formatButton = pickerRow(input, R.string.backlog_date_format,
                () -> showFormatPicker());
        zoneButton = pickerRow(input, R.string.timezone_hint,
                () -> showZonePicker());
        windowButton = pickerRow(input, R.string.window_hint,
                () -> showWindowPicker());
        refreshPickerLabels();
        Button scan = new MaterialButton(requireActivity()); scan.setText(R.string.find_matches); input.addView(scan); scan.setOnClickListener(v -> scan());
        status = new TextView(requireActivity()); status.setText(R.string.no_chat); MaterialUi.caption(status); root.addView(status); status.setPaddingRelative(0,pad/2,0,pad/2);
        batchReview = new MaterialButton(requireActivity());
        batchReview.setOnClickListener(v -> reviewBatch());
        root.addView(batchReview);
        updateBatchButton();
        results = new LinearLayout(requireActivity()); results.setOrientation(LinearLayout.VERTICAL); root.addView(results);
        new Appearance(requireActivity()).tint(root);
        android.text.TextWatcher optionsWatcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                invalidateMatchOptions();
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        };
        dayFirst.setOnCheckedChangeListener((button, checked) -> invalidateMatchOptions());
        zone.addTextChangedListener(optionsWatcher);
        minutes.addTextChangedListener(optionsWatcher);
        return scroll;
    }

    private MaterialButton pickerRow(LinearLayout parent, int label, Runnable action) {
        MaterialButton row = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        row.setAllCaps(false);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL
                | android.view.Gravity.START);
        row.setCornerRadius(MaterialUi.dp(requireContext(), 16));
        row.setOnClickListener(v -> action.run());
        parent.addView(row, new LinearLayout.LayoutParams(
                -1, MaterialUi.dp(requireContext(), 56)));
        LinearLayout.LayoutParams params =
                (LinearLayout.LayoutParams) row.getLayoutParams();
        params.topMargin = MaterialUi.dp(requireContext(), 8);
        row.setTag(label);
        return row;
    }

    private void refreshPickerLabels() {
        if (formatButton != null) formatButton.setText(
                getString(R.string.backlog_date_format) + ": "
                        + getString(dayFirst.isChecked()
                                ? R.string.backlog_format_dmy
                                : R.string.backlog_format_mdy) + "  \u203a");
        if (zoneButton != null) zoneButton.setText(
                getString(R.string.timezone_hint) + ": "
                        + zone.getText().toString() + "  \u203a");
        if (windowButton != null) windowButton.setText(
                getString(R.string.window_hint) + ": "
                        + minutes.getText().toString() + "  \u203a");
    }

    /** Scrolling single-choice list picker, alignment standard. */
    private void listPicker(int title, List<String> options, int checked,
            java.util.function.IntConsumer onPick) {
        LinearLayout content = MaterialUi.column(requireActivity());
        int inset = MaterialUi.dp(requireContext(), 24);
        content.setPaddingRelative(inset, MaterialUi.dp(requireContext(), 8), inset, 0);
        ScrollView scroll = new ScrollView(requireActivity());
        scroll.addView(content);
        AlertDialog dialog = MaterialUi.dialog(requireActivity())
                .setTitle(title).setView(scroll)
                .setNegativeButton(R.string.close, null).create();
        for (int i = 0; i < options.size(); i++) {
            int index = i;
            MaterialButton row = new MaterialButton(requireActivity(), null,
                    i == checked
                            ? com.google.android.material.R.attr.materialButtonStyle
                            : com.google.android.material.R.attr.materialButtonOutlinedStyle);
            row.setText(options.get(i));
            row.setAllCaps(false);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL
                    | android.view.Gravity.START);
            row.setCornerRadius(MaterialUi.dp(requireContext(), 16));
            row.setOnClickListener(v -> { dialog.dismiss(); onPick.accept(index); });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    -1, MaterialUi.dp(requireContext(), 52));
            params.bottomMargin = MaterialUi.dp(requireContext(), 8);
            content.addView(row, params);
        }
        dialog.show();
    }

    private void showFormatPicker() {
        listPicker(R.string.backlog_date_format,
                List.of(getString(R.string.backlog_format_dmy) + "  (25/12/2026)",
                        getString(R.string.backlog_format_mdy) + "  (12/25/2026)"),
                dayFirst.isChecked() ? 0 : 1,
                index -> {
                    dayFirst.setChecked(index == 0);
                    refreshPickerLabels();
                });
    }

    private void showZonePicker() {
        List<String> zones = new ArrayList<>(ZoneId.getAvailableZoneIds());
        Collections.sort(zones);
        listPicker(R.string.timezone_hint, zones,
                Math.max(zones.indexOf(zone.getText().toString()), 0),
                index -> {
                    zone.setText(zones.get(index));
                    refreshPickerLabels();
                });
    }

    private void showWindowPicker() {
        List<String> windows = List.of("5", "10", "15", "30", "60", "120");
        listPicker(R.string.window_hint, windows,
                Math.max(windows.indexOf(minutes.getText().toString()), 0),
                index -> {
                    minutes.setText(windows.get(index));
                    refreshPickerLabels();
                });
    }

    private void showBacklogHelp() {
        // Example prepared from the selected format/timezone/window.
        String exampleDate = dayFirst.isChecked() ? "25/12/2026" : "12/25/2026";
        String explanation = getString(R.string.backlog_help_body) + "\n\n"
                + getString(R.string.backlog_explain_example, exampleDate,
                        zone.getText().toString(), minutes.getText().toString());
        MaterialUi.dialog(requireActivity())
                .setTitle(R.string.backlog_help)
                .setMessage(explanation)
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.backlog_help_copy, (d, w) -> {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) requireActivity()
                                    .getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(android.content.ClipData
                            .newPlainText("BeatDrop Backlog", explanation));
                    status.setText(R.string.backlog_help_copied);
                }).show();
    }
    private void invalidateMatchOptions() {
        if (!matchingContextActive) return;
        matchingContextActive = false;
        operation.begin();
        if (thumbnailRequest != null) thumbnailRequest.cancel();
        clearBatch();
        results.removeAllViews();
        status.setText(R.string.backlog_options_changed);
    }

    private AlertDialog openPasteDialog() {
        EditText input = new EditText(requireActivity());
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setMinLines(4);
        input.setMaxLines(8);
        input.setHint(R.string.backlog_paste_hint);
        AlertDialog dialog = MaterialUi.dialog(requireActivity())
                .setTitle(R.string.backlog_paste_chat)
                .setView(MaterialUi.field(requireActivity(), input,
                        R.string.backlog_paste_hint))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.backlog_use_chat_text, null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = input.getText().toString();
            if (value.isBlank()) {
                input.setError(getString(R.string.backlog_paste_empty));
                return;
            }
            if (value.length() > MAX_CHAT_BYTES || value.getBytes(StandardCharsets.UTF_8).length > MAX_CHAT_BYTES) {
                input.setError(getString(R.string.backlog_paste_too_large));
                return;
            }
            operation.begin();
            if (thumbnailRequest != null) thumbnailRequest.cancel();
            reading = false;
            imported = value;
            matchingContextActive = false;
            clearBatch();
            results.removeAllViews();
            status.setText(R.string.imported);
            dialog.dismiss();
        });
        return dialog;
    }

    @Override public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request != PICK || result != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        Object requestId = operation.begin();
        if (thumbnailRequest != null) thumbnailRequest.cancel();
        reading = true;
        matchingContextActive = false;
        clearBatch();
        results.removeAllViews(); status.setText(R.string.reading);
        worker.execute(() -> {
            try (InputStream stream = requireContext().getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IOException("Cannot open export");
                ByteArrayOutputStream buffer = new ByteArrayOutputStream(); byte[] chunk = new byte[8192]; int n;
                while ((n = stream.read(chunk)) != -1) { if (buffer.size() + n > MAX_CHAT_BYTES) throw new IOException("Export exceeds 20 MB"); buffer.write(chunk,0,n); }
                String value = buffer.toString(StandardCharsets.UTF_8.name());
                postIfCurrent(requestId, () -> { reading = false; imported = value; clearBatch(); status.setText(R.string.imported); });
            } catch (Exception e) { postIfCurrent(requestId, () -> { reading = false; status.setText(getString(R.string.import_failed,e.getMessage())); }); }
        });
    }
    private void scan() {
        if (reading) return;
        if (imported == null) { status.setText(R.string.import_first); return; }
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (requireContext().checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED && !(Build.VERSION.SDK_INT >= 34 && requireContext().checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(Build.VERSION.SDK_INT >= 34 ? new String[]{permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED} : new String[]{permission},PERMISSION); return;
        }
        final String text = imported; final boolean dmy = dayFirst.isChecked(); final ZoneId tz; final int window;
        try { tz = ZoneId.of(zone.getText().toString().trim()); window = Integer.parseInt(minutes.getText().toString()); if (window < 1 || window > 120) throw new IllegalArgumentException(); }
        catch (RuntimeException e) { status.setText(R.string.invalid_options); return; }
        Object requestId = operation.begin();
        if (thumbnailRequest != null) thumbnailRequest.cancel();
        clearBatch();
        matchingContextActive = true;
        results.removeAllViews(); status.setText(R.string.matching);
        worker.execute(() -> {
            try {
                Backlog.ParseResult parsed = Backlog.parse(text,dmy);
                List<Backlog.Video> videos = readVideos();
                List<Backlog.Match> matches = Backlog.match(parsed.entries(),videos,tz,Duration.ofMinutes(window));
                postIfCurrent(requestId, () -> render(requestId,parsed,matches,videos.size(),tz));
            } catch (Exception e) { postIfCurrent(requestId, () -> status.setText(getString(R.string.scan_failed,e.getMessage()))); }
        });
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants) {
        super.onRequestPermissionsResult(code,permissions,grants);
        if (code == PERMISSION) { if (Arrays.stream(grants).anyMatch(g -> g == PackageManager.PERMISSION_GRANTED)) scan(); else status.setText(R.string.denied); }
    }
    private List<Backlog.Video> readVideos() {
        Uri base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] fields = {"_id","_display_name","datetaken","duration"};
        List<Backlog.Video> videos = new ArrayList<>();
        try (Cursor c = requireContext().getContentResolver().query(base,fields,"datetaken > 0",null,"datetaken DESC")) {
            if (c != null) while(c.moveToNext()) videos.add(new Backlog.Video(ContentUris.withAppendedId(base,c.getLong(0)).toString(),c.getString(1),Instant.ofEpochMilli(c.getLong(2)),c.getLong(3)));
        }
        return videos;
    }
    private void render(Object requestId, Backlog.ParseResult parsed, List<Backlog.Match> matches,
            int count, ZoneId tz) {
        Map<String, List<MaterialButton>> thumbnailTargets = new LinkedHashMap<>();
        results.removeAllViews(); long found = matches.stream().filter(m -> !m.candidates().isEmpty()).count();
        status.setText(getString(R.string.summary,parsed.entries().size(),count,found,parsed.skippedLines()));
        for (Backlog.Match match : matches) {
            LinearLayout card=results;
            TextView label = new TextView(requireActivity()); label.setText(getString(R.string.entry_label,match.entry().matchTime(),match.entry().phone(),getString(match.entry().explicitTime()?R.string.explicit:R.string.message_time))); MaterialUi.rowTitle(label); card.addView(label);
            if (match.candidates().isEmpty()) { TextView none = new TextView(requireActivity()); MaterialUi.secondary(none); none.setText(match.timeNotUnique() ? R.string.backlog_clock_change : R.string.no_candidate); card.addView(none); }
            int candidates = match.candidates().size();
            if (candidates > 0) {
                TextView confidence = new TextView(requireActivity());
                confidence.setText(getResources().getQuantityString(
                        R.plurals.backlog_time_matches_hint, candidates, candidates));
                card.addView(confidence);
            }
            for (Backlog.Candidate candidate : match.candidates()) {
                String id = candidate.video().id();
                MaterialButton b = new MaterialButton(requireActivity());
                b.setAllCaps(false);
                b.setIconResource(R.drawable.ic_nav_videos);
                b.setIconSize(Math.round(44 * getResources().getDisplayMetrics().density));
                b.setText(getString(R.string.candidate, CLIP_TIMESTAMP.format(candidate.video().start().atZone(tz)), candidate.video().name(), candidate.distanceSeconds()));
                card.addView(b);
                b.setOnClickListener(v -> reviewVideo(candidate.video(), tz));
                if (VideoAttachment.isLocalVideo(id) && (thumbnailTargets.containsKey(id)
                        || thumbnailTargets.size() < THUMBNAIL_LIMIT)) {
                    thumbnailTargets.computeIfAbsent(id, ignored -> new ArrayList<>()).add(b);
                }
            }
        }
        populateThumbnails(requestId, thumbnailTargets);
    }

    private void populateThumbnails(Object requestId, Map<String, List<MaterialButton>> targets) {
        if (Build.VERSION.SDK_INT < 29 || targets.isEmpty()) return;
        if (thumbnailRequest != null) thumbnailRequest.cancel();
        CancellationSignal request = new CancellationSignal();
        thumbnailRequest = request;
        thumbnailWorker.execute(() -> {
            for (Map.Entry<String, List<MaterialButton>> target : targets.entrySet()) {
                if (request.isCanceled() || Thread.currentThread().isInterrupted()) return;
                Bitmap thumbnail;
                try {
                    thumbnail = requireContext().getContentResolver().loadThumbnail(Uri.parse(target.getKey()), new Size(144, 144), request);
                } catch (IOException | RuntimeException unavailable) {
                    // This candidate still remains reviewable if the provider cannot supply a preview.
                    continue;
                }
                if (thumbnail == null) continue;
                postIfCurrent(requestId, () -> {
                    for (MaterialButton b : target.getValue()) {
                        b.setIconTint(null);
                        b.setIcon(new BitmapDrawable(getResources(), thumbnail));
                    }
                });
            }
        });
    }

    private AlertDialog reviewVideo(Backlog.Video video, ZoneId tz) {
        if (!VideoAttachment.isLocalVideo(video.id())) {
            status.setText(R.string.video_unavailable);
            return null;
        }
        Uri uri = Uri.parse(video.id());
        String time = CLIP_TIMESTAMP.format(video.start().atZone(tz));
        String name = video.name() != null && !video.name().trim().isEmpty()
                ? video.name() : getString(R.string.unnamed_video);
        return MaterialUi.dialog(requireActivity())
                .setTitle(getString(R.string.library_review_title, name, time))
                .setItems(new CharSequence[]{getString(R.string.play_video), getString(R.string.mark_video),
                        getString(R.string.share_video), getString(R.string.backlog_add_to_batch)}, (dialog, which) -> {
                    if (which == 0) playVideo(uri);
                    else if (which == 1) {
                        new MarkStore(requireActivity()).mark(video.id());
                        status.setText(R.string.mark_added);
                    } else if (which == 2) confirmShareVideo(uri, name, time);
                    else addToBatch(video.id(), getString(R.string.library_review_title, name, time));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void addToBatch(String id, String label) {
        if (!VideoAttachment.isLocalVideo(id)) return;
        if (!batch.containsKey(id) && batch.size() >= BATCH_LIMIT) {
            status.setText(getString(R.string.backlog_batch_limit, BATCH_LIMIT));
            return;
        }
        batch.putIfAbsent(id, label);
        updateBatchButton();
    }

    private void updateBatchButton() {
        batchReview.setText(getString(R.string.backlog_review_batch, batch.size()));
        batchReview.setVisibility(batch.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    private void clearBatch() {
        batch.clear();
        updateBatchButton();
    }

    private AlertDialog reviewBatch() {
        if (batch.isEmpty()) return null;
        List<String> ids = List.copyOf(batch.keySet());
        CharSequence[] labels = ids.stream().map(batch::get).toArray(CharSequence[]::new);
        boolean[] included = new boolean[ids.size()];
        Arrays.fill(included, true);
        return MaterialUi.dialog(requireActivity())
                .setTitle(R.string.backlog_batch_title)
                .setMultiChoiceItems(labels, included, (dialog, index, checked) -> {
                    included[index] = checked;
                    boolean hasSelection = false;
                    for (boolean selected : included) hasSelection |= selected;
                    ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(hasSelection);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.backlog_mark_batch, (dialog, which) -> {
                    List<String> selectedIds = new ArrayList<>();
                    for (int index = 0; index < ids.size(); index++) {
                        if (included[index]) selectedIds.add(ids.get(index));
                    }
                    if (!selectedIds.isEmpty()) validateAndMarkBatch(ids, selectedIds);
                })
                .show();
    }

    private void validateAndMarkBatch(List<String> reviewedIds, List<String> selectedIds) {
        long foregroundGeneration = shareForegroundGeneration;
        Object requestId = operation.begin();
        worker.execute(() -> {
            boolean allReadable = selectedIds.stream().allMatch(id -> canReadClip(Uri.parse(id)));
            postIfCurrent(requestId, () -> {
                if (foregroundGeneration != shareForegroundGeneration) return;
                if (!allReadable) {
                    status.setText(R.string.backlog_batch_unavailable);
                    return;
                }
                MarkStore store = new MarkStore(requireActivity());
                VideoSelection selection = store.load();
                for (String id : selectedIds) selection.setMarked(id, true);
                store.save(selection);
                // Preserve any rows selected after this review started.
                for (String id : reviewedIds) batch.remove(id);
                updateBatchButton();
                status.setText(R.string.backlog_batch_marked);
            });
        });
    }

    private void playVideo(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "video/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) {
            status.setText(R.string.no_player);
        } catch (SecurityException e) {
            status.setText(R.string.video_unavailable);
        }
    }

    private void confirmShareVideo(Uri uri, String name, String time) {
        MaterialUi.dialog(requireActivity())
                .setTitle(getString(R.string.library_review_title, name, time))
                .setMessage(R.string.backlog_share_file_confirmation)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.backlog_open_share_menu, (dialog, which) -> shareVideo(uri))
                .show();
    }

    private void shareVideo(Uri uri) {
        // A MediaStore row can go stale after matching or while confirmation is open.
        long foregroundGeneration = shareForegroundGeneration;
        Object requestId = operation.begin();
        worker.execute(() -> {
            boolean readable = canReadClip(uri);
            postIfCurrent(requestId, () -> {
                if (foregroundGeneration != shareForegroundGeneration) return;
                if (readable) openShareChooser(uri);
                else status.setText(R.string.video_unavailable);
            });
        });
    }

    private boolean canReadClip(Uri uri) {
        if (!VideoAttachment.isLocalVideo(uri.toString())) return false;
        try (InputStream stream = requireContext().getContentResolver().openInputStream(uri)) {
            return stream != null && stream.read() != -1;
        } catch (IOException | SecurityException | IllegalArgumentException | IllegalStateException failure) {
            return false;
        }
    }

    private void openShareChooser(Uri uri) {
        // No inferred recipient, contact information, chat export, or other attachment
        // is placed in the Intent. The user chooses the destination in Android.
        Intent share = LocalShare.intent(List.of(uri.toString()), getString(R.string.share_video));
        try {
            startActivity(Intent.createChooser(share, getString(R.string.share_video)));
            status.setText(R.string.share_opened);
        } catch (ActivityNotFoundException e) {
            status.setText(R.string.no_share_app);
        } catch (SecurityException e) {
            status.setText(R.string.video_unavailable);
        }
    }

    private void postIfCurrent(Object requestId, Runnable update) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (isAdded() && getView() != null) operation.completeIfCurrent(requestId, update);
        });
    }

    @Override public void onPause() {
        shareForegroundGeneration++;
        super.onPause();
    }

    @Override public void onDestroy() { operation.invalidate(); worker.shutdownNow();
        if (thumbnailRequest != null) thumbnailRequest.cancel();
        thumbnailWorker.shutdownNow();
        super.onDestroy(); }
}
