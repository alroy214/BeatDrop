package com.alroy.beatdrop;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.text.InputType;
import android.widget.LinearLayout;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Offline local library. A mark is not a send instruction. */
public class MainActivity extends AppCompatActivity {
    private static final int VIDEO_PERMISSION = 21;
    private LocalEventControl localEvent;
    private LocalTabs.MountedHost navigation;
    private static final String VIDEO_FILTER_STATE = "localVideoNameFilter";
    private static final String EVENT_ONLY_STATE = "localEventOnly";
    private static final String PENDING_EVENT_REVIEW_STATE = "pendingEventReview";
    private static final String MARKED_ONLY_STATE = "localVideoMarkedOnly";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private List<LocalMedia.Clip> clips = List.of();
    private List<LocalMedia.Clip> shownClips = List.of();
    private VideoSelection selection;
    private MarkStore marks;
    private RecipientStore recipients;
    private PhotosLinkStore photosLinks;
    private EventStore events;
    private boolean eventOnly;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener eventStateListener =
            (preferences, key) -> {
                if ((key == null || "active".equals(key)) && !events.active() && eventOnly) {
                    eventOnly = false;
                    applyEventFilter();
                }
            };
    private Button eventButton;
    private CameraEnrollment.Control cameraControl;
    private List<LocalMedia.Clip> allClips = List.of();
    private ListView list;
    private android.widget.EditText videoFilter;
    private Button clearVideoFilter;
    private Button markSearchMatches;
    private Button showMatchingVideos;
    private com.google.android.material.checkbox.MaterialCheckBox markedOnly;
    private TextView hiddenSearchNotice;
    private Set<String> hiddenByVideoSearch = Set.of();
    private TextView status;
    private Button share, shareByRecipient, clear, clearUnavailable, refresh;
    private boolean busy, loadedFullLibrary;
    private int generation;
    private Object pendingLibraryShare;
    private androidx.appcompat.app.AlertDialog videoPreviewDialog;
    private boolean resumingVideoPreview;
    private boolean pendingEventReview;
    private boolean showEventControls;
    private String photosOperationVideo;
    private String photosOperationName;
    private String appliedAppearance;

    @Override public void onCreate(Bundle state) {
        Appearance appearance = new Appearance(this);
        appliedAppearance = appearance.key();
        appearance.apply(this);
        super.onCreate(state);
        showEventControls = EventTileService.OPEN_EVENT.equals(getIntent().getAction());
        pendingEventReview = EventMonitorService.REVIEW.equals(getIntent().getAction())
                || (state != null && state.getBoolean(PENDING_EVENT_REVIEW_STATE));
        getIntent().setAction(null);
        marks = new MarkStore(this);
        recipients = new RecipientStore(this);
        photosLinks = new PhotosLinkStore(this);
        events = new EventStore(this);
        eventOnly = EventSession.restoreEventOnly(events.active(),
                state == null ? null : state.getBoolean(EVENT_ONLY_STATE, true));
        selection = marks.load();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad);
            }
            return insets;
        });
        TextView title = new TextView(this);
        title.setText(R.string.library_title); title.setTextSize(26); root.addView(title);
        TextView hint = new TextView(this);
        hint.setText(R.string.library_hint); root.addView(hint);
        eventButton = button(root, R.string.start_event, this::toggleEvent);
        cameraControl = new CameraEnrollment.Control(this, this::requestOrRefresh);
        root.addView(cameraControl);
        share = button(root, R.string.share_marked, this::confirmShare);
        shareByRecipient = button(root, R.string.share_by_recipient, this::chooseRecipient);
        clear = button(root, R.string.clear_marks, this::confirmClear);
        clearUnavailable = button(root, R.string.clear_unavailable_marks, this::confirmClearUnavailable);
        clearUnavailable.setVisibility(View.GONE);
        refresh = button(root, R.string.refresh_library, this::requestOrRefresh);
        status = new TextView(this); root.addView(status);
        videoFilter = new android.widget.EditText(this);
        videoFilter.setHint(R.string.library_search);
        videoFilter.setSingleLine(true);
        if (state != null) videoFilter.setText(state.getString(VIDEO_FILTER_STATE, ""));
        videoFilter.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.addView(videoFilter, new LinearLayout.LayoutParams(0, -2, 1f));
        clearVideoFilter = new Button(this, null, android.R.attr.borderlessButtonStyle);
        clearVideoFilter.setText(R.string.library_clear_search);
        clearVideoFilter.setVisibility(View.GONE);
        clearVideoFilter.setOnClickListener(v -> {
            videoFilter.setText("");
            root.requestFocus();
            android.view.inputmethod.InputMethodManager keyboard =
                    getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(videoFilter.getWindowToken(), 0);
        });
        searchRow.addView(clearVideoFilter, new LinearLayout.LayoutParams(-2, -2));
        root.addView(searchRow);
        markSearchMatches = new Button(this, null, android.R.attr.borderlessButtonStyle);
        markSearchMatches.setVisibility(View.GONE);
        markSearchMatches.setOnClickListener(v -> toggleVisibleSearchMatches());
        LinearLayout filters = new LinearLayout(this);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        markedOnly = new com.google.android.material.checkbox.MaterialCheckBox(this);
        markedOnly.setText(R.string.library_marked_only);
        markedOnly.setChecked(state != null && state.getBoolean(MARKED_ONLY_STATE));
        filters.addView(markedOnly, new LinearLayout.LayoutParams(0, -2, 1));
        filters.addView(markSearchMatches, new LinearLayout.LayoutParams(-2, -2));
        root.addView(filters);
        showMatchingVideos = new Button(this, null, android.R.attr.borderlessButtonStyle);
        showMatchingVideos.setText(R.string.library_show_matching_videos);
        showMatchingVideos.setVisibility(View.GONE);
        showMatchingVideos.setOnClickListener(v -> markedOnly.setChecked(false));
        root.addView(showMatchingVideos);
        hiddenSearchNotice = new TextView(this);
        hiddenSearchNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hiddenSearchNotice.setVisibility(View.GONE);
        root.addView(hiddenSearchNotice);
        list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((parent, view, position, id) -> {
            selection.setMarked(shownClips.get(position).id(), list.isItemChecked(position));
            marks.save(selection);
            if (markedOnly.isChecked()) renderRows();
            updateStatus();
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            review(shownClips.get(position)); return true;
        });
        markedOnly.setOnCheckedChangeListener((button, checked) -> {
            renderRows(); updateStatus();
        });
        videoFilter.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                applyEventFilter();
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        root.setFocusableInTouchMode(true);
        localEvent = new LocalEventControl(this, error -> {
            status.setText(error);
            if (navigation != null && navigation.selected() != LocalTabs.VIDEOS) {
                android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
            }
        }, baseline -> {
            allClips = baseline;
            eventOnly = true;
            applyEventFilter();
        });
        navigation = new LocalTabs.MountedHost(this, root, state, () -> {
            cancelLibraryShareAndRefreshStatus();
            localEvent.toggle();
        }, this::cancelLibraryShareAndRefreshStatus, () -> {
            selection = marks.load();
            renderRows();
            updateStatus();
        });
        appearance.tint(root);
        root.requestFocus();
        updateStatus();
    }
    void returnToVideos() { navigation.select(LocalTabs.VIDEOS); }

    private Button button(LinearLayout root, int label, Runnable action) {
        Button button = new MaterialButton(this);
        button.setText(label); root.addView(button);
        button.setOnClickListener(v -> action.run()); return button;
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        navigation.save(state);
        state.putString(VIDEO_FILTER_STATE, videoFilter.getText().toString());
        state.putBoolean(MARKED_ONLY_STATE, markedOnly.isChecked());
        state.putBoolean(EVENT_ONLY_STATE, eventOnly);
        state.putBoolean(PENDING_EVENT_REVIEW_STATE, pendingEventReview);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == XposedProviderActions.PHOTOS_REQUEST) {
            String video = photosOperationVideo, name = photosOperationName;
            photosOperationVideo = null; photosOperationName = null;
            if (video != null && result == RESULT_OK && data != null) {
                try {
                    String link = PhotosLink.validate(data.getStringExtra(XposedProviderActions.LINK));
                    new MaterialAlertDialogBuilder(this).setTitle(name)
                            .setMessage(getString(R.string.handoff_confirm,link))
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(R.string.handoff_save,(d,w) -> {
                                photosLinks.save(video,link); renderRows(); updateStatus();
                            }).show();
                } catch (IllegalArgumentException failure) { status.setText(R.string.photos_link_invalid); }
            } else if (video != null) android.widget.Toast.makeText(this,R.string.xposed_action_unavailable,android.widget.Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (EventMonitorService.REVIEW.equals(intent.getAction())) {
            pendingEventReview = true;
            return;
        }
        if (EventTileService.OPEN_EVENT.equals(intent.getAction())) {
            showEventControls = true;
            if (!busy) showEventControlsIfRequested();
        }
    }
    private void showEventControlsIfRequested() {
        if (!showEventControls || busy || isFinishing() || isDestroyed()) return;
        showEventControls = false;
        if (events.active()) toggleEvent();
        else new MaterialAlertDialogBuilder(this).setTitle(R.string.start_event)
                .setMessage(R.string.tile_start_confirmation)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.start_event, (d, w) -> toggleEvent()).show();
    }
    @Override protected void onStart() {
        super.onStart();
        events.observe(eventStateListener);
    }
    @Override protected void onStop() {
        events.unobserve(eventStateListener);
        super.onStop();
    }
    @Override protected void onResume() {
        super.onResume();
        resumingVideoPreview = true;
        if (!appliedAppearance.equals(new Appearance(this).key())) {
            recreate();
            return;
        }
        selection = marks.load();
        if (!events.active()) eventOnly = false;
        else if (pendingEventReview) {
            eventOnly = true;
            returnToVideos();
        }
        pendingEventReview = false;
        if (!busy) refreshLibrary();
        showEventControlsIfRequested();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && cameraControl != null) cameraControl.refresh();
    }
    @Override protected void onPause() {
        resumingVideoPreview = false;
        if (videoPreviewDialog != null) videoPreviewDialog.dismiss();
        if (cancelPendingLibraryShare()) updateStatus();
        super.onPause();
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
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        requestPermissions(Build.VERSION.SDK_INT >= 34
                ? new String[]{permission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
                : new String[]{permission}, VIDEO_PERMISSION);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (cameraControl != null) cameraControl.refresh();
        if (code == VIDEO_PERMISSION) refreshLibrary();
    }
    private void refreshLibrary() { refreshLibrary(List.of()); }
    private void refreshLibrary(List<String> confirmedUnavailable) {
        refreshLibrary(confirmedUnavailable, List.of());
    }
    private void refreshLibrary(List<String> confirmedUnavailable, List<String> unreadableReview) {
        cancelPendingLibraryShare();
        int request = ++generation;
        loadedFullLibrary = false;
        boolean fullAccessAtStart = hasFullAccess();
        if (!hasAccess()) {
            allClips = List.of(); clips = List.of(); busy = false; renderRows(); updateStatus(); return;
        }
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                List<LocalMedia.Clip> loaded = LocalMedia.read(getContentResolver());
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    allClips = loaded;
                    loadedFullLibrary = fullAccessAtStart && hasFullAccess();
                    if (loadedFullLibrary && !confirmedUnavailable.isEmpty()) {
                        Set<String> stillAvailable = available();
                        for (String id : confirmedUnavailable) {
                            if (!stillAvailable.contains(id)) selection.setMarked(id, false);
                        }
                        marks.save(selection);
                    }
                    busy = false; applyEventFilter(); showEventControlsIfRequested();
                    if (!unreadableReview.isEmpty() && hasAccess() && available().containsAll(unreadableReview)) {
                        status.setText(R.string.video_unavailable);
                    }
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || request != generation) return;
                    allClips = List.of(); clips = List.of(); busy = false; renderRows(); updateStatus();
                    status.setText(R.string.library_failed); showEventControlsIfRequested();
                });
            }
        });
    }
    private boolean hasFullAccess() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }
    private void toggleEvent() {
        if (isFinishing() || isDestroyed()) return;
        if (cancelPendingLibraryShare()) updateStatus();
        if (events.active()) {
            new MaterialAlertDialogBuilder(this).setTitle(R.string.event_active)
                    .setItems(new CharSequence[]{getString(eventOnly ? R.string.show_all : R.string.show_event),
                            getString(R.string.open_camera), getString(R.string.enable_monitor), getString(R.string.stop_event)}, (d, which) -> {
                        if (which == 0) { eventOnly = !eventOnly; applyEventFilter(); }
                        else if (which == 1) openCamera();
                        else if (which == 2) enableMonitor();
                        else { localEvent.stop(); eventOnly = false; applyEventFilter(); }
                    }).setNegativeButton(android.R.string.cancel, null).show();
            return;
        }
        localEvent.start();
    }
    private void enableMonitor() {
        localEvent.resumeMonitor();
    }
    private void applyEventFilter() {
        hiddenByVideoSearch = Set.of();
        if (eventOnly && events.active()) {
            if (!hasFullAccess()) {
                clips = List.of(); renderRows(); updateStatus(); status.setText(R.string.event_full_permission); return;
            }
            List<String> ids = new ArrayList<>();
            for (LocalMedia.Clip clip : allClips) ids.add(clip.id());
            Set<String> added = new HashSet<>(EventSession.newVideos(events.baseline(), ids));
            List<LocalMedia.Clip> filtered = new ArrayList<>();
            for (LocalMedia.Clip clip : allClips) if (added.contains(clip.id())) filtered.add(clip);
            clips = filtered;
        } else clips = allClips;
        String query = videoSearchKey(videoFilter.getText().toString().trim());
        if (!query.isEmpty()) {
            String[] terms = query.split("\\s+");
            List<LocalMedia.Clip> matches = new ArrayList<>();
            Set<String> hidden = new HashSet<>();
            for (LocalMedia.Clip clip : clips) {
                if (matchesVideoName(clip.name(), terms)) matches.add(clip);
                else hidden.add(clip.id());
            }
            clips = matches;
            hiddenByVideoSearch = hidden;
        }
        renderRows(); updateStatus();
    }

    private static boolean matchesVideoName(String name, String[] normalizedTerms) {
        if (name == null) return false;
        String normalizedName = videoSearchKey(name);
        for (String term : normalizedTerms) {
            if (!normalizedName.contains(term)) return false;
        }
        return true;
    }
    private static final java.util.regex.Pattern SEARCH_ACCENTS =
            java.util.regex.Pattern.compile("[\u0300-\u036f]+");

    private static String videoSearchKey(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        String decomposed = java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD);
        String folded = SEARCH_ACCENTS.matcher(decomposed).replaceAll("");
        return folded.isEmpty() ? lower : folded;
    }

    private void openCamera() {
        try { startActivity(new Intent(android.provider.MediaStore.INTENT_ACTION_VIDEO_CAMERA)); }
        catch (ActivityNotFoundException | SecurityException e) { status.setText(R.string.camera_unavailable); }
    }
    private void renderRows() {
        ArrayList<String> labels = new ArrayList<>();
        DateTimeFormatter format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(getResources().getConfiguration().getLocales().get(0))
                .withZone(ZoneId.systemDefault());
        if (markedOnly.isChecked()) {
            List<LocalMedia.Clip> marked = new ArrayList<>();
            for (LocalMedia.Clip clip : clips) if (selection.contains(clip.id())) marked.add(clip);
            shownClips = marked;
        } else shownClips = clips;
        for (LocalMedia.Clip clip : shownClips) {
            String name = clip.name() == null || clip.name().trim().isEmpty() ? getString(R.string.unnamed_video) : clip.name();
            String date = clip.recordedMillis() > 0 ? format.format(Instant.ofEpochMilli(clip.recordedMillis())) : getString(R.string.unknown_date);
            String duration = clip.durationMillis() > 0
                    ? elapsedVideoTime(clip.durationMillis()) : getString(R.string.library_duration_unknown);
            String label = getString(R.string.library_row, name, date, duration);
            List<String> assigned = recipients.get(clip.id());
            if (!assigned.isEmpty()) label += "\n" + getString(R.string.assigned_to, String.join(", ", assigned));
            if (!photosLinks.get(clip.id()).isEmpty()) label += "\n" + getString(R.string.photos_link_saved);
            labels.add(label);
        }
        list.clearChoices();
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_multiple_choice, labels));
        for (int i = 0; i < shownClips.size(); i++) {
            list.setItemChecked(i, selection.contains(shownClips.get(i).id()));
        }
    }
    private Set<String> available() {
        Set<String> ids = new HashSet<>();
        for (LocalMedia.Clip clip : allClips) ids.add(clip.id());
        return ids;
    }
    private void updateStatus() {
        eventButton.setText(events.active() ? R.string.event_active : R.string.start_event);
        eventButton.setEnabled(!busy);
        int count = selection.snapshot().size();
        int unavailable = 0;
        Set<String> visible = available();
        int markedOutsideSearch = 0;
        for (String id : selection.snapshot()) {
            if (!visible.contains(id)) unavailable++;
            else if (hiddenByVideoSearch.contains(id)) markedOutsideSearch++;
        }
        boolean showHiddenSearchNotice = !busy && hasAccess() && markedOutsideSearch > 0;
        if (showHiddenSearchNotice) {
            String message = getResources().getQuantityString(
                    R.plurals.library_marked_hidden_by_search, markedOutsideSearch, markedOutsideSearch);
            if (!message.contentEquals(hiddenSearchNotice.getText())) hiddenSearchNotice.setText(message);
        }
        hiddenSearchNotice.setVisibility(showHiddenSearchNotice ? View.VISIBLE : View.GONE);
        share.setEnabled(!busy && count > 0 && unavailable == 0 && hasAccess());
        shareByRecipient.setEnabled(!busy && hasAccess() && !recipientGroups().isEmpty());
        clearUnavailable.setVisibility(!busy && loadedFullLibrary && hasFullAccess() && unavailable > 0
                ? View.VISIBLE : View.GONE);
        clear.setEnabled(!busy && count > 0); refresh.setEnabled(!busy);
        refresh.setText(hasFullAccess() ? R.string.refresh_library : R.string.choose_library_access);
        list.setEnabled(!busy);
        markedOnly.setEnabled(!busy && hasAccess());
        videoFilter.setEnabled(!busy && hasAccess());
        clearVideoFilter.setEnabled(!busy && hasAccess());
        clearVideoFilter.setVisibility(videoFilter.length() > 0 ? View.VISIBLE : View.GONE);
        boolean showMarkMatches = canEditVisibleSearchMatches();
        if (showMarkMatches) {
            int label = allVisibleSearchMatchesMarked() ? R.string.library_unmark_search_matches
                    : R.string.library_mark_search_matches;
            markSearchMatches.setText(getString(label, clips.size()));
        }
        markSearchMatches.setVisibility(showMarkMatches ? View.VISIBLE : View.GONE);
        showMatchingVideos.setVisibility(!busy && hasAccess() && markedOnly.isChecked()
                && shownClips.isEmpty() && !clips.isEmpty() ? View.VISIBLE : View.GONE);
        if (busy) status.setText(R.string.library_loading);
        else if (!hasAccess()) status.setText(R.string.library_permission);
        else if (!hasFullAccess() && unavailable > 0) status.setText(R.string.library_partial_selection_help);
        else if (markedOnly.isChecked() && shownClips.isEmpty() && unavailable == 0) status.setText(R.string.library_no_marked_matches);
        else if (eventOnly && events.active()) {
            status.setText(getString(R.string.event_summary, shownClips.size(), count, unavailable));
        } else if (unavailable > 0) {
            status.setText(getString(R.string.library_unavailable_summary, shownClips.size(), count, unavailable));
        } else if (clips.isEmpty() && !videoFilter.getText().toString().trim().isEmpty()) {
            status.setText(getString(R.string.library_no_matches, count));
        } else if (clips.isEmpty()) {
            status.setText(R.string.library_empty);
        } else {
            status.setText(getString(R.string.library_ready_summary, shownClips.size(), count));
        }
    }
    private boolean canEditVisibleSearchMatches() {
        return !busy && hasAccess() && !markedOnly.isChecked() && clips.size() >= 2
                && !videoFilter.getText().toString().trim().isEmpty();
    }

    private boolean allVisibleSearchMatchesMarked() {
        for (LocalMedia.Clip clip : clips) {
            if (!selection.contains(clip.id())) return false;
        }
        return true;
    }

    private void toggleVisibleSearchMatches() {
        if (!canEditVisibleSearchMatches()) return;
        boolean mark = !allVisibleSearchMatchesMarked();
        for (LocalMedia.Clip clip : clips) selection.setMarked(clip.id(), mark);
        marks.save(selection);
        renderRows();
        updateStatus();
    }

    private Map<String, List<String>> recipientGroups() {
        List<String> ids = selection.snapshot();
        return Recipients.groups(ids, recipients.forIds(ids));
    }
    private void review(LocalMedia.Clip clip) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(clip.name() == null ? getString(R.string.unnamed_video) : clip.name())
                .setItems(new CharSequence[]{getString(R.string.review_preview_video), getString(R.string.assign_recipients),
                        getString(R.string.delivery_add_recipient),
                        getString(R.string.photos_link_action), getString(R.string.qr_title)}, (dialog, which) -> {
                    if (which == 0) previewLibraryVideo(clip);
                    else if (which == 1) editRecipients(clip.id());
                    else if (which == 2) chooseDeliveryChannel(clip);
                    else if (which == 3) photosMenu(clip);
                    else qrMenu(clip);
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }
    private void qrMenu(LocalMedia.Clip clip) {
        try {
            String id = new QrIdentityStore(this).getOrCreate(clip.id());
            String saved = photosLinks.get(clip.id());
            List<String> actions = new ArrayList<>();
            actions.add(getString(R.string.qr_local));
            if (!saved.isEmpty()) actions.add(getString(R.string.qr_direct));
            new MaterialAlertDialogBuilder(this).setTitle(R.string.qr_title)
                    .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                        try {
                            QrPreview.show(this, which == 0 ? QrIdentity.localPayload(id) : PhotosLink.validate(saved), which != 0);
                        } catch (IllegalArgumentException | IllegalStateException e) { status.setText(R.string.qr_error); }
                    }).setNegativeButton(android.R.string.cancel, null).show();
        } catch (IllegalArgumentException | IllegalStateException e) { status.setText(R.string.qr_error); }
    }
    private void photosMenu(LocalMedia.Clip clip) {
        String saved = photosLinks.get(clip.id());
        List<String> actions = new ArrayList<>();
        actions.add(getString(R.string.open_photos));
        actions.add(getString(R.string.save_photos_link));
        if (!saved.isEmpty()) {
            actions.add(getString(R.string.share_photos_link));
            actions.add(getString(R.string.whatsapp_draft));
        }
        if (XposedStatus.isModuleLoaded()) actions.add(getString(R.string.xposed_create_link));
        new MaterialAlertDialogBuilder(this).setTitle(R.string.photos_link_action)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) openPhotos();
                    else if (which == 1) editPhotosLink(clip);
                    else if (XposedStatus.isModuleLoaded() && which == actions.size()-1) confirmXposedPhotos(clip);
                    else if (which == 2) confirmPhotosLink(saved);
                    else whatsappDraft(clip, saved);
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private void confirmXposedPhotos(LocalMedia.Clip clip) {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.xposed_create_link)
                .setMessage(getString(R.string.xposed_photos_confirmation,clip.name()))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w) -> {
                    try {
                        photosOperationVideo = clip.id(); photosOperationName = clip.name();
                        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(clip.id()),"video/*")
                                .setPackage(PhotosAdapter.PACKAGE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                .putExtra(XposedProviderActions.OP,XposedProviderActions.PHOTOS);
                        startActivityForResult(i,XposedProviderActions.PHOTOS_REQUEST);
                    } catch (ActivityNotFoundException | SecurityException failure) {
                        photosOperationVideo = null; photosOperationName = null;
                        status.setText(R.string.photos_unavailable);
                    }
                }).show();
    }
    private void whatsappDraft(LocalMedia.Clip clip, String link) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_PHONE);
        field.setSingleLine(true);
        field.setHint(R.string.whatsapp_number_hint);
        List<String> numbers = new ArrayList<>();
        for (String label : recipients.get(clip.id())) {
            try { numbers.add("+" + WhatsAppRecipient.digits(label)); }
            catch (IllegalArgumentException ignored) { /* Name or local number requires manual entry. */ }
        }
        if (numbers.size() == 1) field.setText(numbers.get(0));
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.whatsapp_draft).setMessage(R.string.whatsapp_number_message)
                .setView(field).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        String number = "+" + WhatsAppRecipient.digits(field.getText().toString());
                        PhotosLink.validate(link);
                        dialog.dismiss();
                        confirmWhatsApp(clip.id(), number, link);
                    } catch (IllegalArgumentException e) { field.setError(getString(R.string.whatsapp_number_invalid)); }
                }));
        dialog.show();
    }
    private void confirmWhatsApp(String video, String number, String link) {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.whatsapp_draft)
                .setMessage(getString(R.string.whatsapp_confirmation, number))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.queue_add, (d, w) -> enqueue(video, number, link)).show();
    }
    private void enqueue(String video, String number, String link) {
        try {
            boolean added = new DeliveryStore(this).add(DeliveryRequest.associateLink(
                    DeliveryRequest.capture(video, DeliveryChannel.WHATSAPP_DRAFT, number,
                            System.currentTimeMillis()), link));
            status.setText(added ? R.string.queue_added : R.string.queue_duplicate);
            navigation.select(LocalTabs.QUEUE);
        } catch (IllegalStateException | IllegalArgumentException e) { status.setText(R.string.queue_error); }
    }
    private void openPhotos() {
        Intent launch = PhotosAdapter.open(this);
        if (launch == null) { status.setText(R.string.photos_unavailable); return; }
        try { startActivity(launch); }
        catch (ActivityNotFoundException | SecurityException e) { status.setText(R.string.photos_unavailable); }
    }
    private void editPhotosLink(LocalMedia.Clip clip) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        field.setText(photosLinks.get(clip.id()));
        field.setHint(R.string.photos_link_hint);
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.save_photos_link).setMessage(R.string.photos_link_message)
                .setView(field).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        photosLinks.save(clip.id(), field.getText().toString());
                        renderRows(); updateStatus(); dialog.dismiss();
                    } catch (IllegalArgumentException e) { field.setError(getString(R.string.photos_link_invalid)); }
                }));
        dialog.show();
    }
    private void confirmPhotosLink(String link) {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.share_photos_link)
                .setMessage(R.string.photos_share_confirmation)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.share_photos_link, (d, w) -> {
                    try { startActivity(Intent.createChooser(PhotosAdapter.shareLink(link),
                            getString(R.string.share_photos_link))); }
                    catch (ActivityNotFoundException | SecurityException | IllegalArgumentException e) {
                        status.setText(R.string.photos_link_invalid);
                    }
                }).show();
    }

    private void chooseDeliveryChannel(LocalMedia.Clip clip) {
        DeliveryChannel[] channels = DeliveryChannel.values();
        CharSequence[] labels = new CharSequence[channels.length];
        for (int i = 0; i < channels.length; i++) labels[i] = getString(channelLabel(channels[i]));
        new MaterialAlertDialogBuilder(this).setTitle(R.string.delivery_add_recipient)
                .setMessage(R.string.delivery_capture_message)
                .setItems(labels, (dialog, which) -> captureDelivery(clip, channels[which]))
                .setNegativeButton(android.R.string.cancel, null).show();
    }
    private int channelLabel(DeliveryChannel channel) {
        return switch (channel) {
            case QR -> R.string.delivery_channel_qr;
            case INSTAGRAM -> R.string.delivery_channel_instagram;
            case WHATSAPP_DRAFT -> R.string.delivery_channel_whatsapp;
            case EMAIL -> R.string.delivery_channel_email;
        };
    }
    private void captureDelivery(LocalMedia.Clip clip, DeliveryChannel channel) {
        if (channel == DeliveryChannel.QR) {
            new MaterialAlertDialogBuilder(this).setTitle(R.string.delivery_channel_qr)
                    .setMessage(R.string.delivery_qr_confirm_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.queue_add, (d, w) -> {
                        try {
                            String id = new QrIdentityStore(this).getOrCreate(clip.id());
                            enqueueDelivery(clip, DeliveryRequest.captureWithId(id, clip.id(),
                                    channel, null, System.currentTimeMillis()));
                            QrPreview.show(this, QrIdentity.localPayload(id), false);
                        } catch (IllegalArgumentException | IllegalStateException e) {
                            status.setText(R.string.queue_error);
                        }
                    }).show();
            return;
        }
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(switch (channel) {
            case INSTAGRAM -> InputType.TYPE_CLASS_TEXT;
            case WHATSAPP_DRAFT -> InputType.TYPE_CLASS_PHONE;
            case EMAIL -> InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS;
            case QR -> InputType.TYPE_CLASS_TEXT;
        });
        int hint = switch (channel) {
            case INSTAGRAM -> R.string.delivery_instagram_hint;
            case WHATSAPP_DRAFT -> R.string.whatsapp_number_hint;
            case EMAIL -> R.string.delivery_email_hint;
            case QR -> R.string.delivery_channel_qr;
        };
        field.setHint(hint);
        field.setContentDescription(getString(hint));
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(channelLabel(channel)).setMessage(R.string.delivery_capture_message)
                .setView(field).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String identifier = channel.normalizeIdentifier(field.getText().toString());
                dialog.dismiss();
                confirmDelivery(clip, channel, identifier);
            } catch (IllegalArgumentException e) {
                field.setError(getString(R.string.delivery_identifier_invalid));
            }
        }));
        dialog.show();
    }
    private void confirmDelivery(LocalMedia.Clip clip, DeliveryChannel channel, String identifier) {
        new MaterialAlertDialogBuilder(this).setTitle(R.string.delivery_add_recipient)
                .setMessage(getString(R.string.delivery_confirm_message,
                        identifier, getString(channelLabel(channel))))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.queue_add, (d, w) -> enqueueDelivery(clip,
                        DeliveryRequest.capture(clip.id(), channel, identifier,
                                System.currentTimeMillis()))).show();
    }
    private void enqueueDelivery(LocalMedia.Clip clip, DeliveryRequest.Item item) {
        try {
            boolean added = new DeliveryStore(this).add(item);
            selection.setMarked(clip.id(), true);
            marks.save(selection);
            renderRows(); updateStatus();
            status.setText(added ? R.string.delivery_added : R.string.queue_duplicate);
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText(R.string.queue_error);
        }
    }
    private void editRecipients(String id) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setHint(R.string.recipient_hint);
        field.setText(String.join("\n", recipients.get(id)));
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.assign_recipients).setMessage(R.string.recipient_message)
                .setView(field).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        List<String> labels = Recipients.parse(field.getText().toString());
                        recipients.put(id, labels);
                        if (!labels.isEmpty()) { selection.setMarked(id, true); marks.save(selection); }
                        renderRows(); updateStatus(); dialog.dismiss();
                    } catch (IllegalArgumentException e) { field.setError(getString(R.string.recipient_invalid)); }
                }));
        dialog.show();
    }
    private void chooseRecipient() {
        List<String> reviewedMarks = selection.snapshot();
        Map<String, List<String>> groups = recipientGroups();
        List<String> names = new ArrayList<>(groups.keySet());
        if (names.isEmpty()) return;
        new MaterialAlertDialogBuilder(this).setTitle(R.string.share_by_recipient)
                .setItems(names.stream().map(name -> getString(R.string.recipient_group, name, groups.get(name).size()))
                        .toArray(CharSequence[]::new), (dialog, which) -> {
                    String name = names.get(which);
                    List<String> ids = groups.get(name);
                    if (!shareReviewIsCurrent(ids, name, reviewedMarks)) {
                        status.setText(R.string.share_review_changed); return;
                    }
                    new MaterialAlertDialogBuilder(this).setTitle(R.string.share_by_recipient)
                            .setMessage(getString(R.string.recipient_share_confirmation, ids.size(), name))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.share_video, (d, w) -> openShare(ids, name, reviewedMarks)).show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private void confirmClearUnavailable() {
        if (busy || !loadedFullLibrary || !hasFullAccess()) return;
        Set<String> visible = available();
        List<String> unavailable = new ArrayList<>();
        for (String id : selection.snapshot()) if (!visible.contains(id)) unavailable.add(id);
        if (unavailable.isEmpty()) return;
        new MaterialAlertDialogBuilder(this).setTitle(R.string.clear_unavailable_marks)
                .setMessage(R.string.clear_unavailable_marks_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_unavailable_marks, (d, w) -> {
                    if (!busy && hasFullAccess()) refreshLibrary(unavailable);
                }).show();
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
        var builder = new MaterialAlertDialogBuilder(this).setTitle(R.string.share_marked)
                .setMessage(shareReviewMessage(ids))
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(ids.size() == 1 ? R.string.review_remove_only_mark : R.string.review_edit_selection,
                        (d, w) -> {
                            if (ids.size() == 1) removeReviewedMark(ids, 0);
                            else chooseMarkToRemove(ids);
                        })
                .setPositiveButton(R.string.share_video, (d, w) -> openShare(ids));
        if (ids.size() == 1) {
            android.widget.FrameLayout actions = new android.widget.FrameLayout(this);
            int inset = (int) (24 * getResources().getDisplayMetrics().density);
            actions.setPaddingRelative(inset, 0, inset, 0);
            Button preview = new Button(this, null, android.R.attr.borderlessButtonStyle);
            preview.setText(R.string.review_preview_video);
            actions.addView(preview, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.START));
            var dialog = builder.setView(actions).create();
            preview.setOnClickListener(v -> {
                if (!shareReviewIsCurrent(ids)) return;
                dialog.dismiss();
                previewReviewedVideo(ids, 0, shareReviewNames(ids, reviewClipsById()).get(0));
            });
            dialog.show();
        } else {
            builder.show();
        }
    }
    private void chooseMarkToRemove(List<String> ids) {
        if (!shareReviewIsCurrent(ids)) return;
        List<String> names = shareReviewNames(ids, reviewClipsById());
        CharSequence[] choices = new CharSequence[names.size()];
        for (int i = 0; i < names.size(); i++) {
            choices[i] = getString(R.string.review_remove_mark_item, i + 1, names.get(i));
        }
        new MaterialAlertDialogBuilder(this).setTitle(R.string.review_remove_mark_title)
                .setNeutralButton(R.string.review_reverse_order, (d, w) -> reverseReviewOrder(ids))
                .setPositiveButton(R.string.review_preview_video, (d, w) -> chooseVideoToPreview(ids))
                .setItems(choices, (dialog, which) -> removeReviewedMark(ids, which))
                .setNegativeButton(R.string.back_to_share_review, (d, w) -> resumeShareReview(ids))
                .setOnCancelListener(d -> resumeShareReview(ids))
                .show();
    }
    private void chooseVideoToPreview(List<String> ids) {
        if (!shareReviewIsCurrent(ids)) return;
        CharSequence[] names = shareReviewNames(ids, reviewClipsById()).toArray(new CharSequence[0]);
        new MaterialAlertDialogBuilder(this).setTitle(R.string.review_preview_video)
                .setItems(names, (d, which) -> previewReviewedVideo(ids, which, names[which]))
                .setNegativeButton(R.string.back_to_share_review, (d, w) -> resumeShareReview(ids))
                .setOnCancelListener(d -> resumeShareReview(ids))
                .show();
    }
    private void previewReviewedVideo(List<String> ids, int position, CharSequence name) {
        if (!shareReviewIsCurrent(ids)) return;
        showVideoPreview(ids.get(position), name, R.string.back_to_share_review,
                () -> resumeShareReview(ids));
    }
    private void previewLibraryVideo(LocalMedia.Clip clip) {
        if (busy || !hasAccess() || !available().contains(clip.id())) {
            status.setText(R.string.video_unavailable);
            return;
        }
        CharSequence name = clip.name() == null ? getString(R.string.unnamed_video) : clip.name();
        showVideoPreview(clip.id(), name, android.R.string.cancel, null);
    }
    private void showVideoPreview(String id, CharSequence name, int closeLabel, Runnable onDismiss) {
        if (videoPreviewDialog != null || !resumingVideoPreview || isFinishing() || isDestroyed()) return;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        float density = getResources().getDisplayMetrics().density;
        int inset = Math.round(24 * density);
        content.setPaddingRelative(inset, 0, inset, Math.round(8 * density));
        android.widget.VideoView player = new android.widget.VideoView(this);
        player.setId(R.id.video_preview_surface);
        player.setContentDescription(getString(R.string.review_preview_video));
        TextView playbackStatus = new TextView(this);
        playbackStatus.setText(R.string.review_preview_loading);
        playbackStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        playbackStatus.setGravity(android.view.Gravity.CENTER);
        var viewport = new android.widget.FrameLayout(this);
        viewport.addView(player, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER));
        content.addView(viewport, new LinearLayout.LayoutParams(-1, Math.round(180 * density)));
        content.addView(playbackStatus);
        Button playback = new MaterialButton(this);
        playback.setText(R.string.review_preview_play);
        content.addView(playback);
        playback.setEnabled(false);
        playback.setOnClickListener(v -> {
            if (player.isPlaying()) {
                player.pause();
                playback.setText(R.string.review_preview_play);
            } else {
                playbackStatus.setText(R.string.review_preview_ready);
                player.start();
                playback.setText(R.string.review_preview_pause);
            }
        });
        var dialog = new MaterialAlertDialogBuilder(this).setTitle(name).setView(content)
                .setNegativeButton(closeLabel, null).create();
        videoPreviewDialog = dialog;
        dialog.setOnDismissListener(d -> {
            player.stopPlayback();
            if (videoPreviewDialog == dialog) videoPreviewDialog = null;
            if (onDismiss != null && resumingVideoPreview && !isFinishing() && !isDestroyed()) onDismiss.run();
        });
        player.setOnPreparedListener(media -> {
            playbackStatus.setText(R.string.review_preview_ready);
            playback.setEnabled(true);
        });
        player.setOnCompletionListener(media -> {
            playbackStatus.setText(R.string.review_preview_finished);
            playback.setText(R.string.review_preview_replay);
        });
        player.setOnErrorListener((media, what, extra) -> {
            playbackStatus.setText(R.string.video_unavailable);
            playback.setEnabled(false);
            return true;
        });
        dialog.show();
        try {
            player.setVideoURI(Uri.parse(id));
        } catch (SecurityException | IllegalArgumentException failure) {
            playbackStatus.setText(R.string.video_unavailable);
            playback.setEnabled(false);
        }
    }
    private void reverseReviewOrder(List<String> ids) {
        if (!shareReviewIsCurrent(ids)) return;
        selection.clear();
        for (int i = ids.size() - 1; i >= 0; i--) selection.setMarked(ids.get(i), true);
        marks.save(selection);
        renderRows();
        updateStatus();
        confirmShare();
    }
    private void removeReviewedMark(List<String> ids, int index) {
        if (!shareReviewIsCurrent(ids)) return;
        selection.setMarked(ids.get(index), false);
        marks.save(selection);
        renderRows();
        updateStatus();
        if (ids.size() > 1) confirmShare();
    }
    private void resumeShareReview(List<String> ids) {
        if (shareReviewIsCurrent(ids)) confirmShare();
        else if (!busy) status.setText(R.string.share_review_changed);
    }
    private boolean shareReviewIsCurrent(List<String> ids) {
        return !busy && hasAccess() && selection.matchesReview(ids, available());
    }
    private boolean shareReviewIsCurrent(List<String> ids, String recipient, List<String> reviewedMarks) {
        if (recipient == null) return shareReviewIsCurrent(ids);
        return !busy && hasAccess()
                && selection.matchesRecipientReview(reviewedMarks, ids, recipientGroups().get(recipient), available());
    }
    private String shareReviewMessage(List<String> ids) {
        StringBuilder message = new StringBuilder(getResources().getQuantityString(
                R.plurals.share_marked_message, ids.size(), ids.size()));
        Map<String, LocalMedia.Clip> clipsById = reviewClipsById();
        long duration = reviewDurationMillis(ids, clipsById);
        if (duration > 0) {
            message.append("\n").append(getString(R.string.share_review_total_duration, elapsedVideoTime(duration)));
        }
        message.append("\n");
        List<String> names = shareReviewNames(ids, clipsById);
        for (int i = 0; i < names.size(); i++) {
            message.append("\n").append(getString(R.string.review_remove_mark_item, i + 1, names.get(i)));
        }
        return message.toString();
    }
    private static String elapsedVideoTime(long positiveMillis) {
        return android.text.format.DateUtils.formatElapsedTime(1 + (positiveMillis - 1) / 1000);
    }
    private Map<String, LocalMedia.Clip> reviewClipsById() {
        Map<String, LocalMedia.Clip> clipsById = new HashMap<>();
        for (LocalMedia.Clip clip : allClips) clipsById.put(clip.id(), clip);
        return clipsById;
    }
    private static long reviewDurationMillis(List<String> ids, Map<String, LocalMedia.Clip> clipsById) {
        long total = 0;
        for (String id : ids) {
            LocalMedia.Clip clip = clipsById.get(id);
            if (clip == null || clip.durationMillis() <= 0 || clip.durationMillis() > Long.MAX_VALUE - total) {
                return 0;
            }
            total += clip.durationMillis();
        }
        return total;
    }
    private List<String> shareReviewNames(List<String> ids, Map<String, LocalMedia.Clip> clipsById) {
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            LocalMedia.Clip clip = clipsById.get(id);
            String name = clip == null || clip.name() == null
                    ? "" : clip.name().replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ").trim();
            if (name.isEmpty()) name = getString(R.string.unnamed_video);
            names.add(name);
        }
        return names;
    }
    private void cancelLibraryShareAndRefreshStatus() {
        if (cancelPendingLibraryShare()) updateStatus();
    }
    private boolean cancelPendingLibraryShare() {
        if (pendingLibraryShare == null) return false;
        pendingLibraryShare = null;
        busy = false;
        return true;
    }
    private boolean finishLibraryShare(Object request) {
        if (isFinishing() || isDestroyed() || pendingLibraryShare != request) return false;
        cancelPendingLibraryShare();
        updateStatus();
        return true;
    }
    private void openShare(List<String> ids) { openShare(ids, null, ids); }
    private void openShare(List<String> ids, String recipient, List<String> reviewedMarks) {
        if (busy || isFinishing() || isDestroyed()) return;
        if (!shareReviewIsCurrent(ids, recipient, reviewedMarks)) {
            status.setText(R.string.share_review_changed);
            return;
        }
        Object request = new Object();
        pendingLibraryShare = request;
        busy = true; updateStatus();
        worker.execute(() -> {
            try {
                LocalMedia.verifyReadable(getContentResolver(), ids);
            } catch (java.io.IOException | SecurityException error) {
                runOnUiThread(() -> {
                    if (finishLibraryShare(request)) refreshLibrary(List.of(), ids);
                });
                return;
            } catch (RuntimeException failure) {
                runOnUiThread(() -> {
                    if (finishLibraryShare(request)) status.setText(R.string.video_unavailable);
                });
                return;
            }
            runOnUiThread(() -> {
                if (!finishLibraryShare(request)) return;
                if (!shareReviewIsCurrent(ids, recipient, reviewedMarks)) {
                    status.setText(R.string.share_review_changed);
                    return;
                }
                try {
                    Intent send = LocalShare.intent(ids, getString(R.string.share_marked));
                    startActivity(Intent.createChooser(send, getString(R.string.share_marked)));
                    status.setText(R.string.share_opened);
                } catch (ActivityNotFoundException e) { status.setText(R.string.no_share_app); }
                catch (SecurityException | IllegalArgumentException e) { status.setText(R.string.video_unavailable); }
            });
        });
    }
    @Override protected void onDestroy() { generation++; worker.shutdownNow(); super.onDestroy(); }
}
