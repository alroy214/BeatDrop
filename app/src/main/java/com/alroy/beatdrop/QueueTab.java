package com.alroy.beatdrop;

import android.content.ActivityNotFoundException;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;

public final class QueueTab extends androidx.fragment.app.Fragment {
    private static final int IMPORT_STATUS = 41;
    private static final int ROW_INSET_DP = 16;
    private static final int ROW_MIN_HEIGHT_DP = 80;
    private static final int ROW_ICON_SIZE_DP = 24;
    private static final int ROW_ICON_GAP_DP = 12;
    private static final int ROW_TEXT_GAP_DP = 4;
    private static final int ROW_BOTTOM_GAP_DP = 10;
    private static final java.util.concurrent.Executor QR_NETWORK =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private DeliveryStore store;
    private OwnerWhatsAppStore ownerStore;
    private ManagedQrSync managedQr;
    private androidx.activity.result.ActivityResultLauncher<android.content.Intent> driveHandoff;
    private TextView status;
    private boolean resumed;
    private String pendingImportFeedback;
    private LinearLayout deliveryPage, rows, emptyState;
    private FrameLayout backlogContainer;
    private MaterialButtonToggleGroup modeToggle;
    private boolean backlogMode;
    private List<DeliveryRequest.Item> items = List.of();
    private final java.util.Set<String> qrAutoSyncing = new java.util.HashSet<>();

    static QueueTab create(boolean backlog) {
        QueueTab tab = new QueueTab();
        Bundle args = new Bundle();
        args.putBoolean("backlogMode", backlog);
        tab.setArguments(args);
        return tab;
    }

    void setBacklogMode(boolean backlog) {
        backlogMode = backlog;
        if (modeToggle != null) applyMode();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) backlogMode = state.getBoolean("backlogMode");
        else if (getArguments() != null) backlogMode = getArguments().getBoolean("backlogMode");
        store = new DeliveryStore(requireActivity());
        ownerStore = new OwnerWhatsAppStore(requireActivity());
        managedQr = new ManagedQrSync(requireContext().getApplicationContext());
        driveHandoff = registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null)
                        receiveDriveHandoff(result.getData());
                });
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("backlogMode", backlogMode);
    }

    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater,
            android.view.ViewGroup container, Bundle state) {
        android.content.Context c = requireActivity();
        LinearLayout root = MaterialUi.column(c);
        int pad = MaterialUi.dp(c, 16);
        root.setPaddingRelative(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars());
            boolean rtl = androidx.core.view.ViewCompat.getLayoutDirection(v)
                    == androidx.core.view.ViewCompat.LAYOUT_DIRECTION_RTL;
            int startInset = rtl ? bars.right : bars.left;
            int endInset = rtl ? bars.left : bars.right;
            v.setPaddingRelative(pad + startInset, pad + bars.top, pad + endInset, pad);
            return insets;
        });
        MaterialUi.pageHeader(root, R.string.queue_title);
        modeToggle = new MaterialButtonToggleGroup(c);
        modeToggle.setSingleSelection(true);
        modeToggle.setSelectionRequired(true);
        MaterialButton delivery = new MaterialButton(c, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        delivery.setId(R.id.queue_mode_delivery);
        delivery.setText(R.string.queue_mode_delivery); delivery.setAllCaps(false);
        MaterialButton backlog = new MaterialButton(c, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        backlog.setId(R.id.queue_mode_backlog);
        backlog.setText(R.string.backlog_title); backlog.setAllCaps(false);
        modeToggle.addView(delivery, new LinearLayout.LayoutParams(0, -2, 1));
        modeToggle.addView(backlog, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(modeToggle, MaterialUi.spaced(c, 12));
        modeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) { backlogMode = checkedId == R.id.queue_mode_backlog; applyMode(); }
        });
        FrameLayout pages = new FrameLayout(c);
        root.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
        ScrollView deliveryScroll = new ScrollView(c);
        deliveryScroll.setFillViewport(true);
        deliveryPage = MaterialUi.column(c);
        deliveryScroll.addView(deliveryPage, new ScrollView.LayoutParams(-1, -2));
        pages.addView(deliveryScroll, new FrameLayout.LayoutParams(-1, -1));
        deliveryPage.setTag(deliveryScroll);
        status = MaterialUi.body(c, R.string.queue_hint);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        deliveryPage.addView(status, MaterialUi.spaced(c, 12));
        rows = MaterialUi.column(c);
        deliveryPage.addView(rows, MaterialUi.spaced(c, 12));
        emptyState = MaterialUi.emptyState(deliveryPage,
                R.string.queue_empty_title, R.string.queue_empty_body);
        LinearLayout agent = MaterialUi.section(deliveryPage, R.string.muse_connect_title);
        agent.addView(MaterialUi.body(c, new SetupState(c).museConnected()
                ? R.string.muse_connected : R.string.muse_not_connected));
        // No Show details expand here (Eitan changed his mind):
        // Export/Import stay visible on the card.
        MaterialButton export = outlined(R.string.handoff_export_queue, this::confirmExport);
        agent.addView(export, MaterialUi.spaced(c, 8));
        MaterialButton importStatus = outlined(R.string.handoff_import_status, this::openStatusPicker);
        agent.addView(importStatus, MaterialUi.spaced(c, 8));
        if (!(requireActivity() instanceof MainActivity)) {
            MaterialButton done = outlined(R.string.settings_done, () -> TabHost.done(this));
            deliveryPage.addView(done, MaterialUi.spaced(c, 4));
        }
        backlogContainer = new FrameLayout(c);
        backlogContainer.setId(R.id.queue_backlog_container);
        pages.addView(backlogContainer, new FrameLayout.LayoutParams(-1, -1));
        new Appearance(c).tint(root);
        applyMode();
        return root;
    }

    private MaterialButton outlined(int label, Runnable action) {
        MaterialButton button = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(label); button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void applyMode() {
        if (modeToggle == null) return;
        int wanted = backlogMode ? R.id.queue_mode_backlog : R.id.queue_mode_delivery;
        if (modeToggle.getCheckedButtonId() != wanted) modeToggle.check(wanted);
        ((View) deliveryPage.getTag()).setVisibility(backlogMode ? View.GONE : View.VISIBLE);
        backlogContainer.setVisibility(backlogMode ? View.VISIBLE : View.GONE);
        if (backlogMode) {
            var manager = getChildFragmentManager();
            var fragment = manager.findFragmentByTag("queue-backlog");
            if (fragment == null) {
                manager.beginTransaction()
                        .add(R.id.queue_backlog_container, new BacklogTab(), "queue-backlog")
                        .commitNow();
            } else if (fragment.isHidden()) {
                manager.beginTransaction().show(fragment).commitNow();
            }
        }
    }

    @Override public void onResume() {
        super.onResume();
        resumed = true;
        render();
        autoSyncQr();
        if (pendingImportFeedback != null) {
            status.setText(pendingImportFeedback);
            pendingImportFeedback = null;
        }
    }

    @Override public void onPause() {
        resumed = false;
        super.onPause();
    }

    /**
     * QR current flow, automatic (#6): opening the Queue reserves any
     * unreserved QR on the default Firestore resolver, publishes a
     * reserved QR whose link is already ready, and pulls registrations.
     * No origin/key dialog on the happy path; failures stay quiet and
     * the manual actions in the QR dialog remain the retry route.
     * Nothing is sent to recipients here.
     */
    private void autoSyncQr() {
        if (!canUseManagedQr()) return;
        for (DeliveryRequest.Item item : items) {
            if (item.channel() != DeliveryChannel.QR) continue;
            if (item.state() != DeliveryRequest.State.PENDING_LINK
                    && item.state() != DeliveryRequest.State.READY) continue;
            if (!qrAutoSyncing.add(item.id())) continue;
            QR_NETWORK.execute(() -> {
                try {
                    ManagedQr.Entry entry = managedQr.get(item.id());
                    if (entry == null) {
                        managedQr.create(item.id(), ManagedQr.DEFAULT_ORIGIN, "");
                        entry = managedQr.perform(item.id(), ManagedQr.Action.RESERVE, "");
                    } else if (entry.state() == ManagedQr.State.UNCONFIRMED
                            && ManagedQr.firebase(entry.origin())) {
                        entry = managedQr.perform(item.id(), ManagedQr.Action.RESERVE, "");
                    }
                    if (entry.state() == ManagedQr.State.PENDING && item.link() != null) {
                        managedQr.markPublish(item.id(), item.link());
                        entry = managedQr.resumeApproved(item.id(), ManagedQr.Action.PUBLISH);
                    }
                    if (entry.state() == ManagedQr.State.PENDING
                            || entry.state() == ManagedQr.State.READY) {
                        fetchRegistrations(item.id());
                    }
                } catch (java.io.IOException | org.json.JSONException
                        | RuntimeException ignored) {
                    // Quiet: manual QR actions remain available for retry.
                } finally {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                        qrAutoSyncing.remove(item.id());
                        if (resumed && isAdded() && getView() != null) render();
                    });
                }
            });
        }
    }

    private void showImportFeedback(String message) {
        // The picker result may arrive before onResume; the queue refresh must not erase it.
        if (resumed) status.setText(message);
        else pendingImportFeedback = message;
    }
    private void render() {
        if (rows == null) return;
        try {
            items = store.read();
            rows.removeAllViews();
            for (DeliveryRequest.Item item : items) rows.addView(queueRow(item));
            emptyState.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
            status.setText(items.isEmpty() ? R.string.queue_empty : R.string.queue_hint);
        } catch (IllegalStateException e) {
            items = List.of(); rows.removeAllViews();
            emptyState.setVisibility(View.GONE);
            status.setText(R.string.queue_error);
        }
    }

    private View queueRow(DeliveryRequest.Item item) {
        android.content.Context c = requireActivity();
        var card = MaterialUi.card(c);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = MaterialUi.dp(c, ROW_BOTTOM_GAP_DP);
        card.setLayoutParams(params);
        card.setMinimumHeight(MaterialUi.dp(c, ROW_MIN_HEIGHT_DP));
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int pad = MaterialUi.dp(c, ROW_INSET_DP);
        body.setPaddingRelative(pad, pad, pad, pad);
        card.addView(body);
        android.widget.ImageView logo = new android.widget.ImageView(c);
        logo.setImageResource(channelIcon(item.channel()));
        logo.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        logo.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        int logoSize = MaterialUi.dp(c, ROW_ICON_SIZE_DP);
        LinearLayout.LayoutParams logoParams =
                new LinearLayout.LayoutParams(logoSize, logoSize);
        logoParams.setMarginEnd(MaterialUi.dp(c, ROW_ICON_GAP_DP));
        body.addView(logo, logoParams);

        LinearLayout text = MaterialUi.column(c);
        text.setGravity(android.view.Gravity.CENTER_VERTICAL);
        body.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView title = new TextView(c);
        title.setText(item.channel() == DeliveryChannel.QR
                ? getString(R.string.qr_title)
                : item.channel().display(item.identifier()));
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        MaterialUi.rowTitle(title);
        text.addView(title);
        ManagedQr.Entry entry = item.channel() == DeliveryChannel.QR ? managedQr.get(item.id()) : null;
        int stateLabel = entry == null ? label(item) : managedLabel(entry.state());
        TextView subtitle = new TextView(c);
        int metadataLabel = item.channel() == DeliveryChannel.INSTAGRAM
                ? R.string.queue_instagram_muse_title : channelLabel(item.channel());
        subtitle.setText(getString(R.string.queue_row_title,
                getString(stateLabel), getString(metadataLabel)));
        subtitle.setMaxLines(2);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitle.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        MaterialUi.statusLabel(subtitle);
        LinearLayout.LayoutParams subtitleParams = MaterialUi.spaced(c, ROW_TEXT_GAP_DP);
        text.addView(subtitle, subtitleParams);
        card.setContentDescription(title.getText() + ". " + subtitle.getText());
        card.setOnClickListener(v -> review(item));
        return card;
    }

    private int channelIcon(DeliveryChannel channel) {
        return switch (channel) {
            case QR -> R.drawable.ic_channel_qr;
            case INSTAGRAM -> R.drawable.ic_channel_instagram;
            case WHATSAPP_DRAFT -> R.drawable.ic_channel_whatsapp;
            case EMAIL -> R.drawable.ic_channel_email;
        };
    }
    private int channelLabel(DeliveryChannel channel) {
        return switch (channel) {
            case QR -> R.string.delivery_channel_qr;
            case INSTAGRAM -> R.string.delivery_channel_instagram;
            case WHATSAPP_DRAFT -> R.string.delivery_channel_whatsapp;
            case EMAIL -> R.string.delivery_channel_email;
        };
    }
    /**
     * Instagram items are a Muse handoff, never a manual share: the label
     * carries the approval state. Pending labels name the tier's link
     * source (Drive normally, Photos with the module).
     */
    private int label(DeliveryRequest.Item item) {
        if (item.channel() == DeliveryChannel.INSTAGRAM) {
            return switch (item.state()) {
                case PENDING_LINK -> R.string.link_pending_label;
                case READY -> R.string.queue_instagram_ready;
                case AWAITING_APPROVAL -> R.string.queue_instagram_approved;
                case REVIEW_REQUIRED -> R.string.queue_review;
                case SENT -> R.string.queue_sent;
                case FAILED -> R.string.queue_failed;
                case CANCELLED -> R.string.queue_cancelled;
            };
        }
        if (item.state() == DeliveryRequest.State.PENDING_LINK
                && TierDetector.linkSource(requireContext())
                        == CapabilityTier.LinkSource.DRIVE)
            return R.string.delivery_link_pending_drive;
        return label(item.state());
    }
    private int label(DeliveryRequest.State state) {
        return switch (state) {
            case PENDING_LINK -> R.string.queue_pending_link;
            case READY -> R.string.queue_ready;
            case AWAITING_APPROVAL -> R.string.queue_awaiting_approval;
            case REVIEW_REQUIRED -> R.string.queue_review;
            case SENT -> R.string.queue_sent;
            case FAILED -> R.string.queue_failed;
            case CANCELLED -> R.string.queue_cancelled;
        };
    }

    private void confirmExport() {
        MaterialUi.dialog(requireActivity()).setTitle(R.string.handoff_export_queue)
                .setMessage(R.string.handoff_export_warning)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.handoff_export_queue, (d,w) -> exportQueue()).show();
    }
    private void exportQueue() {
        try {
            String json = DeliveryHandoff.exportJson(store.read(), System.currentTimeMillis());
            if (!json.contains("\"items\":[{")) {
                status.setText(R.string.handoff_export_empty); return;
            }
            android.content.Intent share = new android.content.Intent(
                    android.content.Intent.ACTION_SEND).setType("application/json")
                    .putExtra(android.content.Intent.EXTRA_TEXT, json)
                    .putExtra(android.content.Intent.EXTRA_TITLE, "beatdrop-delivery-queue.json");
            startActivity(android.content.Intent.createChooser(share,
                    getString(R.string.handoff_export_queue)));
        } catch (IllegalStateException | android.content.ActivityNotFoundException e) {
            status.setText(R.string.queue_error);
        }
    }
    private void openStatusPicker() {
        try {
            android.content.Intent pick = new android.content.Intent(
                    android.content.Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    .setType("application/json");
            startActivityForResult(pick, IMPORT_STATUS);
        } catch (android.content.ActivityNotFoundException e) {
            status.setText(R.string.handoff_import_error);
        }
    }
    private void importStatus(android.net.Uri uri) {
        try (java.io.InputStream in = requireContext().getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("No stream");
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
                if (buffer.size() > 1_048_576)
                    throw new java.io.IOException("Status file too large");
            }
            byte[] bytes = buffer.toByteArray();
            String raw = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            DeliveryHandoff.ImportResult result =
                    DeliveryHandoff.applyStatus(store.read(), raw);
            store.replaceAll(result.items());
            render();
            showImportFeedback(getString(R.string.handoff_import_done, result.applied(),
                    result.unknownIds().size(), result.ignored()));
        } catch (java.io.IOException | RuntimeException e) {
            showImportFeedback(getString(R.string.handoff_import_error));
        }
    }
    private boolean canUseManagedQr() {
        return requireContext().checkSelfPermission(android.Manifest.permission.INTERNET)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Drive delivery is a Regular-mode capability (issue #220): in the
     * Store build (and the opt-in Drive Preview / managed-QR proof) any
     * pending queue item may upload its video and capture the Drive
     * link, not only QR items. Builds without the Drive activity keep
     * the paste-a-link flow only.
     */
    private boolean canUseDrive() {
        return BuildConfig.DRIVE_DELIVERY && canUseManagedQr();
    }

    private void review(DeliveryRequest.Item item) {
        if (item.channel() == DeliveryChannel.QR
                && (managedQr.get(item.id()) != null || canUseManagedQr())
                && (item.state() == DeliveryRequest.State.PENDING_LINK
                    || item.state() == DeliveryRequest.State.READY)) {
            try { reviewQr(item); }
            catch (IllegalStateException e) { status.setText(R.string.queue_error); }
            return;
        }
        MaterialAlertDialogBuilder dialog = MaterialUi.dialog(requireActivity())
                .setTitle(getString(item.channel() == DeliveryChannel.INSTAGRAM
                                ? R.string.queue_instagram_muse_title
                                : channelLabel(item.channel()))
                        + " " + item.channel().display(item.identifier()))
                .setMessage((item.link() == null ? "" : item.link() + "\n\n") + getString(label(item))
                        + (item.channel() == DeliveryChannel.INSTAGRAM
                                ? "\n\n" + getString(R.string.queue_instagram_note) : ""))
                .setNegativeButton(android.R.string.cancel, null);
        switch (item.state()) {
            case READY -> {
                // Ready items with a link also offer the owner WhatsApp
                // self-forward fallback (main), so actions are a list.
                List<String> labels = new ArrayList<>();
                List<Runnable> actions = new ArrayList<>();
                if (item.channel() == DeliveryChannel.WHATSAPP_DRAFT) {
                    labels.add(getString(R.string.whatsapp_normal));
                    actions.add(() -> chooseLaunch(item, false));
                    labels.add(getString(R.string.whatsapp_business));
                    actions.add(() -> chooseLaunch(item, true));
                } else if (item.channel() == DeliveryChannel.EMAIL) {
                    labels.add(getString(R.string.email_draft));
                    actions.add(() -> launchEmail(item));
                } else if (item.channel() == DeliveryChannel.QR) {
                    labels.add(getString(R.string.queue_qr_show));
                    actions.add(() -> showQr(item));
                    labels.add(getString(R.string.queue_qr_revoke));
                    actions.add(() -> change(item, QrDelivery.revoke(item)));
                }
                if (OwnerWhatsApp.eligible(item)) {
                    labels.add(getString(R.string.queue_self_forward));
                    actions.add(() -> selfForward(item));
                }
                labels.add(getString(R.string.queue_cancel_item));
                actions.add(() -> confirmCancel(item));
                dialog.setItems(labels.toArray(new String[0]),
                        (d, which) -> actions.get(which).run());
            }
            case PENDING_LINK -> {
                if (canUseDrive()) {
                    List<String> labels = new ArrayList<>();
                    List<Runnable> actions = new ArrayList<>();
                    labels.add(getString(R.string.qr_link_drive));
                    actions.add(() -> launchDrive(item));
                    if (item.channel() == DeliveryChannel.QR) {
                        labels.add(getString(R.string.queue_qr_show));
                        actions.add(() -> showQr(item));
                    }
                    labels.add(getString(item.channel() == DeliveryChannel.QR
                            ? R.string.queue_qr_revoke : R.string.queue_cancel_item));
                    actions.add(() -> confirmCancel(item));
                    dialog.setItems(labels.toArray(new String[0]),
                            (d, which) -> actions.get(which).run());
                } else {
                    // Manual link paste removed: automatic Drive/Photos
                    // only. Pending items wait or cancel.
                    if (item.channel() == DeliveryChannel.QR)
                        dialog.setNeutralButton(R.string.queue_qr_show, (d,w) -> showQr(item));
                    dialog.setNegativeButton(item.channel() == DeliveryChannel.QR
                            ? R.string.queue_qr_revoke : R.string.queue_cancel_item,
                            (d,w) -> confirmCancel(item));
                }
            }
            case AWAITING_APPROVAL, REVIEW_REQUIRED -> dialog
                    .setPositiveButton(R.string.queue_confirm_sent, (d,w) -> reconcile(item, true))
                    .setNeutralButton(R.string.queue_confirm_not_sent, (d,w) -> reconcile(item, false));
            case SENT, FAILED, CANCELLED -> dialog.setPositiveButton(R.string.queue_remove,
                    (d,w) -> confirmRemove(item));
        }
        dialog.show();
    }


    private static int managedLabel(ManagedQr.State state) {
        return switch (state) {
            case UNCONFIRMED -> R.string.qr_managed_unconfirmed;
            case PENDING -> R.string.qr_managed_pending;
            case PUBLICATION_PENDING -> R.string.qr_managed_publish_pending;
            case READY -> R.string.qr_managed_ready;
            case REVOCATION_PENDING -> R.string.qr_managed_revoke_pending;
            case REVOKED -> R.string.qr_managed_revoked;
        };
    }

    private void reviewQr(DeliveryRequest.Item item) {
        ManagedQr.Entry entry = managedQr.get(item.id());
        var dialog = MaterialUi.dialog(requireActivity()).setTitle(R.string.delivery_channel_qr)
                .setNegativeButton(android.R.string.cancel, null);
        if (entry == null) {
            List<String> actions = new ArrayList<>();
            List<Runnable> commands = new ArrayList<>();
            if (canUseManagedQr()) {
                actions.add(getString(R.string.qr_managed_enable));
                commands.add(() -> configureQr(item, null));
            }
            if (item.link() == null && canUseDrive()) {
                actions.add(getString(R.string.qr_link_drive));
                commands.add(() -> launchDrive(item));
            }
            actions.add(getString(R.string.queue_cancel_item));
            commands.add(() -> confirmCancel(item));
            dialog.setItems(actions.toArray(new String[0]), (d, i) -> commands.get(i).run()).show();
            return;
        }
        dialog.setMessage(managedLabel(entry.state()));
        switch (entry.state()) {
            case UNCONFIRMED -> dialog
                    .setPositiveButton(R.string.qr_managed_retry_reserve, (d,w) -> configureQr(item, entry))
                    .setNeutralButton(R.string.queue_qr_revoke, (d,w) -> confirmRemoteRevoke(item));
            case PUBLICATION_PENDING -> dialog
                    .setPositiveButton(R.string.qr_managed_publish, (d,w) -> confirmRemotePublish(item))
                    .setNeutralButton(R.string.queue_qr_revoke, (d,w) -> confirmRemoteRevoke(item));
            case PENDING, READY -> {
                dialog.setPositiveButton(R.string.queue_qr_show, (d,w) -> {
                    try {
                        ManagedQr.Entry current = managedQr.get(item.id());
                        QrPreview.show(requireActivity(), current.recipientUrl(), current.state() == ManagedQr.State.READY);
                    } catch (IllegalStateException e) { status.setText(R.string.qr_error); }
                });
                if (entry.state() != ManagedQr.State.READY && item.link() != null)
                    dialog.setNeutralButton(R.string.qr_managed_publish,
                            (d,w) -> confirmRemotePublish(item));
                else if (entry.state() != ManagedQr.State.READY && canUseDrive())
                    dialog.setNeutralButton(R.string.qr_link_drive,
                            (d,w) -> launchDrive(item));
                dialog.setNegativeButton(R.string.queue_qr_revoke, (d,w) -> confirmRemoteRevoke(item));
                checkRegistrations(item);
            }
            case REVOCATION_PENDING -> dialog.setPositiveButton(R.string.qr_managed_retry_revoke,
                    (d,w) -> runQr(item.id(), ManagedQr.Action.REVOKE, ""));
            case REVOKED -> dialog.setPositiveButton(R.string.queue_remove, (d,w) -> confirmRemove(item));
        }
        dialog.show();
    }

    /**
     * Opens the explicit Drive upload/link screen for one pending item.
     * QR items keep their publish-on-return semantics via the qrItem
     * extra; every other channel returns through queueItem and simply
     * becomes ready with the confirmed Drive link.
     */
    private void launchDrive(DeliveryRequest.Item item) {
        try {
            android.content.Intent intent = new android.content.Intent()
                    .setClassName(requireActivity(), "com.alroy.beatdrop.DriveDeliveryActivity")
                    .putExtra("video", item.video()).putExtra("queueItem", item.id());
            if (item.channel() == DeliveryChannel.QR) intent.putExtra("qrItem", item.id());
            driveHandoff.launch(intent);
        } catch (ActivityNotFoundException e) {
            status.setText(R.string.qr_drive_handoff_rejected);
        }
    }

    private void receiveDriveHandoff(android.content.Intent result) {
        if (!canUseDrive()) return;
        try {
            String qrId = result.getStringExtra("qrItem");
            String id = qrId != null ? qrId : result.getStringExtra("queueItem");
            String video = result.getStringExtra("video");
            String link = result.getStringExtra("confirmedDriveLink");
            DeliveryRequest.Item item = store.read().stream()
                    .filter(row -> row.id().equals(id)).findFirst().orElseThrow();
            if (qrId == null) {
                // Regular queue item (WhatsApp/Instagram/email/QR without a
                // managed reservation): the confirmed Drive link makes every
                // pending item for this video ready; nothing is published.
                String canonical = ManagedDriveHandoff.queueLink(item, video, link);
                if (canonical != null) {
                    store.replaceAll(DeliveryRequest.associatePendingForVideo(
                            store.read(), item.video(), canonical));
                }
                render();
                status.setText(R.string.delivery_link_associated);
                return;
            }
            ManagedQr.Entry entry = managedQr.get(id);
            if (entry == null) throw new IllegalStateException("Unreserved QR");
            ManagedDriveHandoff.Plan plan = ManagedDriveHandoff.forward(item, entry.state(), video, link);
            if (!plan.publish()) return; // Duplicate acknowledgment: no writes.
            if (plan.item() != item) {
                store.replaceAll(DeliveryRequest.associatePendingForVideo(
                        store.read(), item.video(), plan.item().link()));
            }
            managedQr.markPublish(id, plan.item().link());
            render();
            runQr(id, ManagedQr.Action.PUBLISH, "");
        } catch (RuntimeException e) {
            status.setText(R.string.qr_drive_handoff_rejected);
        }
    }

    private void configureQr(DeliveryRequest.Item item, ManagedQr.Entry entry) {
        LinearLayout fields = new LinearLayout(requireActivity());
        fields.setOrientation(LinearLayout.VERTICAL);
        int fieldInset = MaterialUi.dp(requireContext(), 24);
        fields.setPaddingRelative(fieldInset, MaterialUi.dp(requireContext(), 8),
                fieldInset, 0);
        android.widget.EditText origin = new android.widget.EditText(requireActivity());
        origin.setHint(R.string.qr_managed_origin);
        origin.setSingleLine();
        origin.setText(entry != null ? entry.origin() : ManagedQr.DEFAULT_ORIGIN);
        if (entry != null) origin.setEnabled(false);
        fields.addView(origin);
        android.widget.EditText key = new android.widget.EditText(requireActivity());
        key.setHint(R.string.qr_managed_key);
        key.setSingleLine();
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        fields.addView(key);
        androidx.appcompat.app.AlertDialog prompt = MaterialUi.dialog(requireActivity())
                .setTitle(R.string.qr_managed_enable).setMessage(R.string.qr_managed_config_note)
                .setView(fields).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.qr_managed_reserve, null).create();
        prompt.setOnShowListener(d -> prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        String secret = key.getText().toString();
                        managedQr.create(item.id(), origin.getText().toString(), secret);
                        prompt.dismiss();
                        runQr(item.id(), ManagedQr.Action.RESERVE, secret);
                    } catch (IllegalStateException | IllegalArgumentException e) {
                        key.setError(getString(R.string.qr_managed_invalid_config));
                    }
                }));
        prompt.show();
    }

    private void confirmRemotePublish(DeliveryRequest.Item item) {
        try {
            String link = ManagedQr.providerLink(item.link());
            MaterialUi.dialog(requireActivity()).setTitle(R.string.qr_managed_publish)
                    .setMessage(getString(R.string.qr_managed_publish_note, link))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.qr_managed_publish, (d,w) -> {
                        try {
                            managedQr.markPublish(item.id(), link);
                            render();
                            runQr(item.id(), ManagedQr.Action.PUBLISH, "");
                        } catch (IllegalStateException e) { status.setText(R.string.queue_error); }
                    }).show();
        } catch (IllegalArgumentException e) { status.setText(R.string.delivery_link_invalid); }
    }

    private void confirmRemoteRevoke(DeliveryRequest.Item item) {
        MaterialUi.dialog(requireActivity()).setTitle(R.string.queue_qr_revoke)
                .setMessage(R.string.qr_managed_revoke_note)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.queue_qr_revoke, (d,w) -> {
                    try {
                        managedQr.markRevoke(item.id());
                        render();
                        runQr(item.id(), ManagedQr.Action.REVOKE, "");
                    } catch (IllegalStateException e) { status.setText(R.string.queue_error); }
                }).show();
    }

    /**
     * Pulls QR self-registrations into the queue. Runs when the owner
     * opens a reserved QR and after publishing its link; dedupe in
     * DeliveryRequest makes repeat checks harmless. Quiet unless new
     * recipients actually arrived.
     */
    private void checkRegistrations(DeliveryRequest.Item item) {
        if (!canUseManagedQr()) return;
        QR_NETWORK.execute(() -> {
            int added;
            try { added = fetchRegistrations(item.id()); }
            catch (java.io.IOException | org.json.JSONException | RuntimeException e) { return; }
            if (added == 0) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (!isAdded() || getView() == null) return;
                render();
                status.setText(getString(R.string.qr_registrations_added, added));
            });
        });
    }

    private int fetchRegistrations(String id) throws java.io.IOException, org.json.JSONException {
        DeliveryRequest.Item item = store.read().stream()
                .filter(row -> row.id().equals(id)).findFirst().orElse(null);
        if (item == null) return 0;
        var registrations = managedQr.registrations(id);
        if (registrations.isEmpty()) return 0;
        java.util.List<DeliveryRequest.Item> before = store.read();
        java.util.List<DeliveryRequest.Item> after = DeliveryRequest.mergeRegistrations(
                before, item.video(), registrations, item.link());
        if (after.size() == before.size()) return 0;
        store.replaceAll(after);
        return after.size() - before.size();
    }

    private void runQr(String id, ManagedQr.Action action, String input) {
        if (!canUseManagedQr()) {
            status.setText(R.string.qr_managed_not_confirmed);
            return;
        }
        status.setText(R.string.qr_managed_checking);
        QR_NETWORK.execute(() -> {
            int outcome;
            try {
                ManagedQr.Entry updated = action == ManagedQr.Action.RESERVE
                        ? managedQr.perform(id, action, input)
                        : managedQr.resumeApproved(id, action);
                outcome = managedLabel(updated.state());
                if (action == ManagedQr.Action.PUBLISH
                        && updated.state() == ManagedQr.State.READY) {
                    try { fetchRegistrations(id); }
                    catch (java.io.IOException | org.json.JSONException | RuntimeException ignored) {
                        // Publication is confirmed; registrations retry on next open.
                    }
                }
            }
            catch (java.io.IOException | org.json.JSONException | RuntimeException e) {
                outcome = R.string.qr_managed_not_confirmed;
            }
            int result = outcome;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (!isAdded() || getView() == null) return;
                render();
                status.setText(result);
            });
        });
    }

    private void showQr(DeliveryRequest.Item item) {
        try {
            QrPreview.show(requireActivity(), QrDelivery.payload(item),
                    QrDelivery.state(item) == QrDelivery.ResolverState.READY);
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText(R.string.qr_error);
        }
    }
    private void launchEmail(DeliveryRequest.Item item) {
        DeliveryRequest.Item pending = DeliveryRequest.beginApproval(item);
        try {
            store.replace(item, pending);
        } catch (IllegalStateException e) { status.setText(R.string.queue_error); return; }
        try {
            startActivity(EmailAdapter.draft(item.identifier(), item.link(),
                    getString(R.string.email_subject), getString(R.string.email_body)));
            store.replace(pending, DeliveryRequest.outcomeUnknown(pending));
            render();
        } catch (ActivityNotFoundException | SecurityException
                | IllegalArgumentException e) {
            try { store.replace(pending, DeliveryRequest.abortApproval(pending)); }
            catch (IllegalStateException ignored) { /* Keep review state if persistence fails. */ }
            render(); status.setText(R.string.email_unavailable);
        }
    }
    private void selfForward(DeliveryRequest.Item item) {
        String owner;
        try {
            owner = ownerStore.get();
        } catch (IllegalStateException e) {
            owner = null;
        }
        if (owner == null) { promptOwnerNumber(item); return; }
        String saved = owner;
        MaterialUi.dialog(requireActivity()).setTitle(R.string.queue_self_forward)
                .setMessage(getString(R.string.self_forward_confirm, OwnerWhatsApp.display(saved)))
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.self_forward_change_number,
                        (d, w) -> promptOwnerNumber(item))
                .setPositiveButton(R.string.self_forward_open,
                        (d, w) -> launchSelfForward(item, saved)).show();
    }
    private void promptOwnerNumber(DeliveryRequest.Item item) {
        android.widget.EditText field = new android.widget.EditText(requireActivity());
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        field.setHint(R.string.whatsapp_number_hint);
        field.setContentDescription(getString(R.string.queue_self_forward));
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(requireActivity())
                .setTitle(R.string.queue_self_forward)
                .setMessage(R.string.self_forward_explain)
                .setView(MaterialUi.field(requireActivity(), field, R.string.delivery_link_hint)).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.self_forward_save_open, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String owner;
            try {
                owner = OwnerWhatsApp.normalize(field.getText().toString());
            } catch (IllegalArgumentException e) {
                field.setError(getString(R.string.whatsapp_number_invalid));
                return;
            }
            try {
                ownerStore.save(owner);
            } catch (IllegalStateException e) {
                dialog.dismiss();
                render();
                status.setText(R.string.self_forward_save_error);
                return;
            }
            dialog.dismiss();
            launchSelfForward(item, owner);
        }));
        dialog.show();
    }
    private void launchSelfForward(DeliveryRequest.Item item, String owner) {
        DeliveryRequest.Item pending = DeliveryRequest.beginApproval(item);
        try {
            store.replace(item, pending);
        } catch (IllegalStateException e) { status.setText(R.string.queue_error); return; }
        try {
            startActivity(WhatsAppAdapter.draft(owner, OwnerWhatsApp.message(item.link()), false));
            store.replace(pending, DeliveryRequest.outcomeUnknown(pending));
            render();
            status.setText(R.string.self_forward_launched);
        } catch (ActivityNotFoundException | SecurityException
                | IllegalArgumentException e) {
            try { store.replace(pending, DeliveryRequest.abortApproval(pending)); }
            catch (IllegalStateException ignored) { /* Keep review state if persistence fails. */ }
            render();
            status.setText(R.string.whatsapp_unavailable);
        }
    }
    private void chooseLaunch(DeliveryRequest.Item item, boolean business) {
        if (BuildConfig.STORE || !XposedStatus.isModuleLoaded()) { launch(item,business,false); return; }
        MaterialUi.dialog(requireActivity()).setTitle(R.string.xposed_send)
                .setMessage(getString(R.string.xposed_send_confirmation,item.identifier(),item.link()))
                .setNegativeButton(android.R.string.cancel,null)
                .setNeutralButton(R.string.xposed_manual_draft,(d,w) -> launch(item,business,false))
                .setPositiveButton(R.string.xposed_send,(d,w) -> launch(item,business,true)).show();
    }
    private void launch(DeliveryRequest.Item item, boolean business, boolean automatic) {
        DeliveryRequest.Item pending = DeliveryRequest.beginApproval(item);
        try {
            store.replace(item, pending);
        } catch (IllegalStateException e) { status.setText(R.string.queue_error); return; }
        try {
            android.content.Intent i = WhatsAppAdapter.draft(item.identifier(),item.link(),business);
            if (automatic) {
                i.putExtra(XposedProviderActions.OP,XposedProviderActions.SEND)
                        .putExtra(XposedProviderActions.NUMBER,item.identifier())
                        .putExtra(XposedProviderActions.LINK,item.link());
                startActivityForResult(i,XposedProviderActions.WHATSAPP_REQUEST);
            } else startActivity(i);
            store.replace(pending, DeliveryRequest.outcomeUnknown(pending));
            render();
        }
        catch (ActivityNotFoundException | SecurityException e) {
            try { store.replace(pending, DeliveryRequest.abortApproval(pending)); }
            catch (IllegalStateException ignored) { /* Keep review-required if persistence fails. */ }
            render(); status.setText(R.string.whatsapp_unavailable);
        }
    }
    @Override public void onActivityResult(int request,int result,android.content.Intent data) {
        super.onActivityResult(request,result,data);
        if (request == IMPORT_STATUS && result == android.app.Activity.RESULT_OK && data != null
                && data.getData() != null) importStatus(data.getData());
        if (request == XposedProviderActions.WHATSAPP_REQUEST)
            android.widget.Toast.makeText(requireActivity(),result == android.app.Activity.RESULT_FIRST_USER ? R.string.xposed_send_attempted
                    : R.string.xposed_action_unavailable,android.widget.Toast.LENGTH_LONG).show();
    }
    private void reconcile(DeliveryRequest.Item item, boolean sent) {
        MaterialUi.dialog(requireActivity()).setTitle(sent ? R.string.queue_confirm_sent : R.string.queue_confirm_not_sent)
                .setMessage(R.string.queue_reconcile_confirmation).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> change(item,
                        item.state() == DeliveryRequest.State.AWAITING_APPROVAL
                                ? (sent ? DeliveryRequest.confirmOutcome(item, true)
                                        : DeliveryRequest.abortApproval(item))
                                : DeliveryRequest.reconcile(item, sent))).show();
    }
    private void change(DeliveryRequest.Item item, DeliveryRequest.Item next) {
        try { store.replace(item, next); render(); }
        catch (IllegalStateException e) { status.setText(R.string.queue_error); }
    }
    private void confirmCancel(DeliveryRequest.Item item) {
        MaterialUi.dialog(requireActivity()).setTitle(R.string.queue_cancel_item)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> change(item, DeliveryRequest.cancel(item))).show();
    }
    private void confirmRemove(DeliveryRequest.Item item) {
        MaterialUi.dialog(requireActivity()).setTitle(R.string.queue_remove)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> {
                    try { store.remove(item); render(); }
                    catch (IllegalStateException e) { status.setText(R.string.queue_error); }
                }).show();
    }
}
