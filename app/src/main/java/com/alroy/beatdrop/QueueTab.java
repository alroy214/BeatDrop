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

public final class QueueTab extends androidx.fragment.app.Fragment {
    private static final int IMPORT_STATUS = 41;
    private static final java.util.concurrent.Executor QR_NETWORK =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private DeliveryStore store;
    private OwnerWhatsAppStore ownerStore;
    private ManagedQrSync managedQr;
    private androidx.activity.result.ActivityResultLauncher<android.content.Intent> driveHandoff;
    private TextView status;
    private boolean resumed;
    private String pendingImportFeedback;
    private ListView list;
    private List<DeliveryRequest.Item> items = List.of();
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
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

    @Override public android.view.View onCreateView(android.view.LayoutInflater inflater,
            android.view.ViewGroup container, Bundle state) {
        LinearLayout root = new LinearLayout(requireActivity()); root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        TextView title = new TextView(requireActivity()); title.setText(R.string.queue_title); title.setTextSize(26); root.addView(title);
        status = new TextView(requireActivity()); root.addView(status);
        MaterialButton done = new MaterialButton(requireActivity()); done.setText(R.string.settings_done); root.addView(done);
        done.setOnClickListener(v -> TabHost.done(this));
        MaterialButton export = new MaterialButton(requireActivity());
        export.setText(R.string.handoff_export_queue); root.addView(export);
        export.setOnClickListener(v -> confirmExport());
        MaterialButton importStatus = new MaterialButton(requireActivity());
        importStatus.setText(R.string.handoff_import_status); root.addView(importStatus);
        importStatus.setOnClickListener(v -> openStatusPicker());
        list = new ListView(requireActivity()); root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setOnItemClickListener((p, v, position, id) -> review(items.get(position)));
        new Appearance(requireActivity()).tint(root);
        return root;
    }
    @Override public void onResume() {
        super.onResume();
        resumed = true;
        render();
        if (pendingImportFeedback != null) {
            status.setText(pendingImportFeedback);
            pendingImportFeedback = null;
        }
    }

    @Override public void onPause() {
        resumed = false;
        super.onPause();
    }

    private void showImportFeedback(String message) {
        // The picker result may arrive before onResume; the queue refresh must not erase it.
        if (resumed) status.setText(message);
        else pendingImportFeedback = message;
    }
    private void render() {
        try {
            items = store.read();
            List<String> labels = new ArrayList<>();
            for (DeliveryRequest.Item item : items) {
                ManagedQr.Entry entry = item.channel() == DeliveryChannel.QR
                        ? managedQr.get(item.id()) : null;
                labels.add(getString(R.string.queue_row, getString(channelLabel(item.channel())),
                        item.channel().masked(item.identifier()),
                        getString(entry == null ? label(item.state()) : managedLabel(entry.state()))));
            }
            list.setAdapter(new ArrayAdapter<>(requireActivity(), android.R.layout.simple_list_item_1, labels));
            status.setText(items.isEmpty() ? R.string.queue_empty : R.string.queue_hint);
        } catch (IllegalStateException e) {
            items = List.of(); list.setAdapter(null); status.setText(R.string.queue_error);
        }
    }
    private int channelLabel(DeliveryChannel channel) {
        return switch (channel) {
            case QR -> R.string.delivery_channel_qr;
            case INSTAGRAM -> R.string.delivery_channel_instagram;
            case WHATSAPP_DRAFT -> R.string.delivery_channel_whatsapp;
            case EMAIL -> R.string.delivery_channel_email;
        };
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
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.handoff_export_queue)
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

    private void review(DeliveryRequest.Item item) {
        if (item.channel() == DeliveryChannel.QR
                && (managedQr.get(item.id()) != null || canUseManagedQr())
                && (item.state() == DeliveryRequest.State.PENDING_LINK
                    || item.state() == DeliveryRequest.State.READY)) {
            try { reviewQr(item); }
            catch (IllegalStateException e) { status.setText(R.string.queue_error); }
            return;
        }
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(getString(channelLabel(item.channel())) + " " + item.channel().masked(item.identifier()))
                .setMessage((item.link() == null ? "" : item.link() + "\n\n") + getString(label(item.state())))
                .setNegativeButton(android.R.string.cancel, null);
        switch (item.state()) {
            case READY -> {
                if (item.channel() == DeliveryChannel.INSTAGRAM)
                    dialog.setMessage((item.link() == null ? "" : item.link() + "\n\n")
                            + getString(R.string.queue_instagram_note));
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
                dialog.setPositiveButton(R.string.queue_associate_link, (d,w) -> associateLink(item));
                if (item.channel() == DeliveryChannel.QR)
                    dialog.setNeutralButton(R.string.queue_qr_show, (d,w) -> showQr(item));
                dialog.setNegativeButton(item.channel() == DeliveryChannel.QR
                        ? R.string.queue_qr_revoke : R.string.queue_cancel_item,
                        (d,w) -> confirmCancel(item));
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

    private void selfForward(DeliveryRequest.Item item) {
        String owner;
        try {
            owner = ownerStore.get();
        } catch (IllegalStateException e) {
            owner = null;
        }
        if (owner == null) { promptOwnerNumber(item); return; }
        String saved = owner;
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.queue_self_forward)
                .setMessage(getString(R.string.self_forward_confirm, OwnerWhatsApp.masked(saved)))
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
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.queue_self_forward)
                .setMessage(R.string.self_forward_explain)
                .setView(field).setNegativeButton(android.R.string.cancel, null)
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
                showImportFeedback(getString(R.string.self_forward_save_error));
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
            showImportFeedback(getString(R.string.self_forward_launched));
        } catch (ActivityNotFoundException | SecurityException
                | IllegalArgumentException e) {
            try { store.replace(pending, DeliveryRequest.abortApproval(pending)); }
            catch (IllegalStateException ignored) { /* Keep review state if persistence fails. */ }
            render();
            showImportFeedback(getString(R.string.whatsapp_unavailable));
        }
    }

    private void reviewQr(DeliveryRequest.Item item) {
        ManagedQr.Entry entry = managedQr.get(item.id());
        var dialog = new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.delivery_channel_qr)
                .setNegativeButton(android.R.string.cancel, null);
        if (entry == null) {
            List<String> actions = new ArrayList<>();
            List<Runnable> commands = new ArrayList<>();
            if (canUseManagedQr()) {
                actions.add(getString(R.string.qr_managed_enable));
                commands.add(() -> configureQr(item, null));
            }
            actions.add(getString(R.string.qr_managed_show_local));
            commands.add(() -> showQr(item));
            if (item.link() == null) {
                actions.add(getString(R.string.queue_associate_link));
                commands.add(() -> associateLink(item));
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
                if (entry.state() != ManagedQr.State.READY) dialog.setNeutralButton(item.link() == null
                                ? R.string.queue_associate_link : R.string.qr_managed_publish,
                        (d,w) -> {
                            if (item.link() == null) chooseLinkSource(item);
                            else confirmRemotePublish(item);
                        });
                dialog.setNegativeButton(R.string.queue_qr_revoke, (d,w) -> confirmRemoteRevoke(item));
            }
            case REVOCATION_PENDING -> dialog.setPositiveButton(R.string.qr_managed_retry_revoke,
                    (d,w) -> runQr(item.id(), ManagedQr.Action.REVOKE, ""));
            case REVOKED -> dialog.setPositiveButton(R.string.queue_remove, (d,w) -> confirmRemove(item));
        }
        dialog.show();
    }

    private void chooseLinkSource(DeliveryRequest.Item item) {
        if (!canUseManagedQr()) { associateLink(item); return; }
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.queue_associate_link)
                .setItems(new String[]{getString(R.string.qr_link_drive), getString(R.string.qr_link_paste)},
                        (d,w) -> {
                            if (w == 1) { associateLink(item); return; }
                            try {
                                driveHandoff.launch(new android.content.Intent()
                                        .setClassName(requireActivity(), "com.alroy.beatdrop.DriveDeliveryActivity")
                                        .putExtra("video", item.video()).putExtra("qrItem", item.id()));
                            } catch (ActivityNotFoundException e) {
                                status.setText(R.string.qr_drive_handoff_rejected);
                            }
                        }).show();
    }

    private void receiveDriveHandoff(android.content.Intent result) {
        if (!canUseManagedQr()) return;
        try {
            String id = result.getStringExtra("qrItem");
            String video = result.getStringExtra("video");
            String link = result.getStringExtra("confirmedDriveLink");
            DeliveryRequest.Item item = store.read().stream()
                    .filter(row -> row.id().equals(id)).findFirst().orElseThrow();
            ManagedQr.Entry entry = managedQr.get(id);
            if (entry == null) throw new IllegalStateException("Unreserved QR");
            ManagedDriveHandoff.Plan plan = ManagedDriveHandoff.forward(item, entry.state(), video, link);
            if (!plan.publish()) return; // Duplicate acknowledgment: no writes.
            if (plan.item() != item) store.replace(item, plan.item());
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
        android.widget.EditText origin = new android.widget.EditText(requireActivity());
        origin.setHint(R.string.qr_managed_origin);
        origin.setSingleLine();
        if (entry != null) { origin.setText(entry.origin()); origin.setEnabled(false); }
        fields.addView(origin);
        android.widget.EditText key = new android.widget.EditText(requireActivity());
        key.setHint(R.string.qr_managed_key);
        key.setSingleLine();
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        fields.addView(key);
        androidx.appcompat.app.AlertDialog prompt = new MaterialAlertDialogBuilder(requireActivity())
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
            new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.qr_managed_publish)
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
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.queue_qr_revoke)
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
    private void associateLink(DeliveryRequest.Item item) {
        android.widget.EditText field = new android.widget.EditText(requireActivity());
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setHint(R.string.delivery_link_hint);
        field.setContentDescription(getString(R.string.queue_associate_link));
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(requireActivity())
                .setTitle(R.string.queue_associate_link)
                .setMessage(R.string.delivery_link_message)
                .setView(field).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                DeliveryLink.Validated link = DeliveryLink.validate(field.getText().toString());
                dialog.dismiss();
                confirmAssociate(item, link);
            } catch (IllegalArgumentException e) {
                field.setError(getString(R.string.delivery_link_invalid));
            }
        }));
        dialog.show();
    }
    private void confirmAssociate(DeliveryRequest.Item item, DeliveryLink.Validated link) {
        int kind = switch (link.kind()) {
            case PHOTOS -> R.string.delivery_link_kind_photos;
            case DRIVE -> R.string.delivery_link_kind_drive;
            case RESOLVER -> R.string.delivery_link_kind_resolver;
        };
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.queue_associate_link)
                .setMessage(getString(R.string.delivery_link_confirm, getString(kind),
                        item.channel().masked(item.identifier()), link.url()))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> {
                    change(item, DeliveryRequest.associateLink(item, link.url()));
                    status.setText(R.string.delivery_link_associated);
                }).show();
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
    private void chooseLaunch(DeliveryRequest.Item item, boolean business) {
        if (!XposedStatus.isModuleLoaded()) { launch(item,business,false); return; }
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.xposed_send)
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
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(sent ? R.string.queue_confirm_sent : R.string.queue_confirm_not_sent)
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
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.queue_cancel_item)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> change(item, DeliveryRequest.cancel(item))).show();
    }
    private void confirmRemove(DeliveryRequest.Item item) {
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.queue_remove)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> {
                    try { store.remove(item); render(); }
                    catch (IllegalStateException e) { status.setText(R.string.queue_error); }
                }).show();
    }
}
