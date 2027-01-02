package com.alroy.beatdrop;

import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.ClearTokenRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.Scope;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Explicit, private Drive upload for one local video; no background scan or automatic sharing. */
public final class DriveDeliveryActivity extends androidx.fragment.app.DialogFragment {
    static final String VIDEO = "video";
    static final String LABEL = "label";
    private String qrItem;
    private String queueItem;
    private ActivityResultLauncher<IntentSenderRequest> authorization;
    private ActivityResultLauncher<Intent> accountPicker;
    private TextView accountLabel;
    private TextView status;
    private Button upload;
    private Button share;
    private Button disconnect;
    private Button discard;
    private DriveReconnectOnlyUi reconnectUi;
    private String video;
    private String label;
    private String accessToken;
    private String fileId;
    private LinkState linkState;
    // Track the actual visible consent dialog, clearing only the dismissed instance.
    private androidx.appcompat.app.AlertDialog activeShareConfirmation;

    public static final class LinkState extends ViewModel {
        DriveLinkReview review = new DriveLinkReview();
        volatile String confirmedPermissionFileId;
        volatile String unresolvedPermissionFileId;
        volatile DriveSyncQueue.ShareBinding admittedShareBinding;
        // UI-thread-only callback correlation; never persist tokens/attempts in bundles.
        DriveSyncNativeRunner.ManualAction manualAction;
        DriveSyncQueue.TapIntent pendingTap;
        DriveSyncNativeRunner.ManualAction pendingLauncherAction;
        String pendingLauncher;
        String pendingLauncherEmail;
        final PrivateDriveReceipt privateReceipt = new PrivateDriveReceipt();
        final MutableLiveData<UploadUi> uploadUi = new MutableLiveData<>();
        final MutableLiveData<LinkUi> linkUi = new MutableLiveData<>();
        final MutableLiveData<DisconnectUi> disconnectUi = new MutableLiveData<>();
        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService privateUploadIo = Executors.newSingleThreadExecutor();
        volatile DriveVideoUpload.Session uploadSession;
        volatile boolean closed;
        String uploadVideo;
        String uploadToken;
        String rejectedLinkToken;
        String rejectedUploadToken;
        android.accounts.Account selectedAccount;

        boolean uploadInProgress() {
            UploadUi state = uploadUi.getValue();
            return state != null && state.running();
        }

        void upload(android.content.Context context, String video, String label, String token,
                DriveSyncNativeRunner.ManualAction action) {
            String email = selectedAccount == null ? null : selectedAccount.name;
            admittedShareBinding = null;
            upload(video, token, () ->
                    uploadOne(context, video, label, new DriveHttpTransport(token), this, email, action));
        }

        void upload(String video, String token, PrivateTransfer transfer) {
            if (closed || uploadInProgress()) return;
            if (!video.equals(uploadVideo)) uploadSession = null;
            uploadVideo = video;
            uploadToken = token;
            uploadUi.setValue(new UploadUi(true, -1, false));
            privateUploadIo.execute(() -> {
                String id = null;
                boolean authorizationExpired = false;
                try {
                    id = transfer.run();
                } catch (DriveVideoUpload.AuthorizationExpired expired) {
                    uploadSession = null;
                    authorizationExpired = true;
                } catch (DriveVideoUpload.ExpiredSession expired) {
                    // Start fresh only after another explicit user action.
                    uploadSession = null;
                } catch (IOException | IllegalArgumentException | SecurityException error) {
                    // A subsequent user-initiated retry can resume the same private upload.
                }
                String result = id;
                boolean reconnect = authorizationExpired;
                main.post(() -> {
                    if (closed) return;
                    if (result != null) {
                        privateReceipt.remember(video, result, token);
                        uploadSession = null;
                    }
                    if (reconnect) {
                        rejectedUploadToken = token;
                        uploadToken = null;
                    }
                    uploadUi.setValue(new UploadUi(false, -1, reconnect));
                });
            });
        }

        void createLink(String video, LinkTransfer transfer) {
            LinkUi current = linkUi.getValue();
            if (closed || (current != null && current.running()) || review.forVideo(video) != null) return;
            linkUi.setValue(new LinkUi(video, true, false, false));
            privateUploadIo.execute(() -> {
                String link = null;
                boolean expired = false;
                try {
                    link = transfer.run();
                } catch (DriveVideoUpload.AuthorizationExpired rejectedToken) {
                    expired = true;
                } catch (IOException | SecurityException | IllegalArgumentException ignored) {
                    // Keep the completed private upload available for an explicit retry.
                }
                String result = link;
                boolean reconnect = expired;
                main.post(() -> {
                    if (closed) return;
                    if (result != null) review.remember(video, result);
                    if (reconnect) {
                        PrivateDriveReceipt.Completed receipt = privateReceipt.forVideo(video);
                        rejectedLinkToken = receipt == null ? null : receipt.token();
                        privateReceipt.expireToken(video);
                        admittedShareBinding = null;
                        uploadToken = null;
                    }
                    linkUi.setValue(new LinkUi(video, false, result != null, reconnect));
                });
            });
        }

        @Override protected void onCleared() {
            closed = true;
            privateUploadIo.shutdownNow();
            privateReceipt.clear();
            admittedShareBinding = null;
            if (manualAction != null) manualAction.attempt().cancel();
            if (pendingTap != null) pendingTap.cancel();
            manualAction = null;
            pendingTap = null;
            pendingLauncherAction = null;
            pendingLauncher = null;
            pendingLauncherEmail = null;
            rejectedLinkToken = null;
            rejectedUploadToken = null;
            uploadToken = null;
            uploadSession = null;
        }
    }
    @FunctionalInterface
    interface PrivateTransfer {
        String run() throws IOException;
    }

    @FunctionalInterface
    interface LinkTransfer {
        String run() throws IOException;
    }

    private record UploadUi(boolean running, int percent, boolean reconnect) {}
    private record LinkUi(String video, boolean running, boolean openOptions, boolean reconnect) {}
    private record DisconnectUi(boolean running, boolean confirmed) {}

    private boolean busy;
    private boolean awaitingConsent;
    private boolean authorizationForLink;
    private static final String AWAITING_CONSENT = "awaiting_drive_consent";
    private static final String AWAITING_LINK_CONSENT = "awaiting_drive_link_consent";

    private boolean finishing;
    private static final int RESULT_OK = Activity.RESULT_OK;
    private Intent intent() { Intent i = new Intent(); Bundle a = getArguments(); if (a != null) i.putExtras(a); return i; }
    private void finish() { finishing = true; dismissAllowingStateLoss(); }
    private boolean isFinishing() { return finishing || !isAdded(); }
    private boolean isDestroyed() { return !isAdded(); }
    private void setResult(int code, Intent data) { Bundle b = new Bundle(); if (data != null && data.getExtras() != null) b.putAll(data.getExtras()); getParentFragmentManager().setFragmentResult("driveDelivery", b); }
    private android.content.Context getApplicationContext() { return requireActivity().getApplicationContext(); }
    private void runOnUiThread(Runnable r) { if (isAdded()) requireActivity().runOnUiThread(r); }
    @Override public Dialog onCreateDialog(Bundle saved) {
        setCancelable(true);
        video = intent().getStringExtra(VIDEO);
        label = intent().getStringExtra(LABEL);
        qrItem = intent().getStringExtra("qrItem");
        queueItem = intent().getStringExtra("queueItem");
        if (!VideoAttachment.isLocalVideo(video)) {
            finish();
            return new Dialog(requireActivity());
        }
        if (label == null || label.isBlank()) label = getString(R.string.unnamed_video);

        accountPicker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            DriveSyncNativeRunner.ManualAction action = takeLauncher("account");
            if (action == null || !awaitingConsent || isFinishing() || isDestroyed()) return;
            awaitingConsent = false;
            Intent data = result.getData();
            String name = data == null ? null : data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME);
            String type = data == null ? null : data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_TYPE);
            if (result.getResultCode() != RESULT_OK || name == null || name.isBlank() || !"com.google".equals(type)) {
                showIdle(R.string.drive_authorization_cancelled);
                return;
            }
            if (!action.attempt().allowsEmail(name)) {
                showIdle(R.string.drive_authorization_cancelled);
                return;
            }
            linkState.selectedAccount = new android.accounts.Account(name, type);
            accountLabel.setText(name);
            authorizeSelectedAccount(action);
        });
        authorization = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(),
                result -> onAuthorizationResult(result.getResultCode(), result.getData()));

        LinearLayout root = new LinearLayout(requireActivity());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        LinearLayout panel = new LinearLayout(requireActivity());
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(requireActivity());
        title.setText(R.string.drive_delivery_title);
        panel.addView(title);
        TextView subtitle = new TextView(requireActivity());
        subtitle.setText(label);
        panel.addView(subtitle);
        accountLabel = new TextView(requireActivity());
        panel.addView(accountLabel);
        status = new TextView(requireActivity());
        status.setText(R.string.drive_private_explainer);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(status);
        LinearLayout reconnectPanel = new LinearLayout(requireActivity());
        reconnectPanel.setOrientation(LinearLayout.VERTICAL);
        panel.addView(reconnectPanel);
        upload = new MaterialButton(requireActivity());
        upload.setText(R.string.drive_upload_private);
        upload.setOnClickListener(v -> authorizeUpload());
        panel.addView(upload);
        share = new MaterialButton(requireActivity());
        share.setText(R.string.drive_create_link);
        share.setEnabled(false);
        share.setOnClickListener(v -> confirmSharing());
        panel.addView(share);
        disconnect = new MaterialButton(requireActivity(), null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        disconnect.setText(R.string.drive_disconnect);
        disconnect.setAllCaps(false);
        disconnect.setOnClickListener(v -> {
            // Do not race a consent/upload/link operation. Durable encrypted recovery
            // remains, but it cannot be used until the same Drive account authorizes.
            if (busy) return;
            clearPendingAction();
            DriveSyncQueue.DisconnectIntent stop = DriveSyncQueue.disconnectTap();
            setBusy(R.string.drive_disconnect);
            linkState.disconnectUi.setValue(new DisconnectUi(true, false));
            // The confirmed stop must not be dropped by ViewModel shutdown if the
            // dialog closes before its worker starts. One bounded user-action thread.
            try { new Thread(() -> {
                boolean disconnected;
                try (stop) {
                    DriveSyncNativeRunner.queue(getApplicationContext()).disconnectOwned(video);
                    disconnected = true;
                } catch (IOException | SecurityException failure) { disconnected = false; }
                boolean confirmed = disconnected;
                linkState.main.post(() -> linkState.disconnectUi.setValue(new DisconnectUi(false, confirmed)));
            }, "beatdrop-drive-disconnect").start(); } catch (RuntimeException unavailable) {
                stop.close();
                linkState.disconnectUi.setValue(new DisconnectUi(false, false));
            }
        });
        panel.addView(disconnect);
        discard = new MaterialButton(requireActivity(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        discard.setText(R.string.drive_discard_local_copy);
        discard.setOnClickListener(v -> {
            if (busy) return;
            new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.drive_discard_local_copy)
                    .setMessage(R.string.drive_discard_local_copy_note)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.drive_discard_local_copy, (d,w) -> discardLocalCopy())
                    .show();
        });
        panel.addView(discard);
        Button done = new MaterialButton(requireActivity());
        done.setText(android.R.string.cancel);
        done.setOnClickListener(v -> finish());
        panel.addView(done);
        ScrollView scroll = new ScrollView(requireActivity());
        scroll.setFillViewport(true);
        scroll.addView(panel, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        Dialog popup =
        MaterialUi.dialog(requireActivity()).setView(root).setOnDismissListener(d -> finish()).create();
        linkState = new ViewModelProvider(this).get(LinkState.class);
        reconnectUi = new DriveReconnectOnlyUi((AppCompatActivity) requireActivity(), video, reconnectPanel, linkState.privateUploadIo,
                () -> !busy && !awaitingConsent && linkState.pendingTap == null &&
                        linkState.manualAction == null && linkState.pendingLauncherAction == null &&
                        linkState.disconnectUi.getValue() == null && activeShareConfirmation == null,
                () -> setBusy(R.string.drive_authorizing), this::reconnectFinished,
                this::renderIdleButtons);
        if (linkState.selectedAccount != null) accountLabel.setText(linkState.selectedAccount.name);
        PrivateDriveReceipt.Completed previous = linkState.privateReceipt.forVideo(video);
        boolean restoringPending = saved != null && saved.getBoolean(AWAITING_CONSENT);
        if (linkState.review.forVideo(video) != null) {
            if (!restoringPending) showIdle(R.string.drive_link_ready);
        } else if (previous != null) {
            fileId = previous.fileId();
            accessToken = previous.token();
            if (!restoringPending) showIdle(accessToken == null ? R.string.drive_link_reconnect : R.string.drive_uploaded_private);
        }
        if (restoringPending) {
            awaitingConsent = true;
            authorizationForLink = saved.getBoolean(AWAITING_LINK_CONSENT);
            setBusy(R.string.drive_authorizing);
        }
        linkState.uploadUi.observe(this, this::renderPrivateUpload);
        linkState.linkUi.observe(this, this::renderLinkCreation);
        linkState.disconnectUi.observe(this, this::renderDisconnect);
        reconnectUi.refreshIfUnrequested();
        return popup;
    }

    @Override public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // Save only the pending user interaction, not tokens or file/link details.
        outState.putBoolean(AWAITING_CONSENT, awaitingConsent);
        outState.putBoolean(AWAITING_LINK_CONSENT, awaitingConsent && authorizationForLink);
    }

    /** The tap itself performs only atomic in-memory ordering. Durable capture
     * is worker-only, and it must finish before any token refresh or picker. */
    private void captureAction(boolean explicitRetry, java.util.function.Consumer<DriveSyncNativeRunner.ManualAction> ready) {
        if (linkState.pendingLauncherAction != null || linkState.pendingTap != null) return;
        DriveSyncQueue.TapIntent tap = DriveSyncQueue.manualTap(video, explicitRetry);
        if (!tap.current()) {
            tap.cancel();
            showIdle(R.string.drive_reconnect_session_lost);
            return;
        }
        linkState.pendingTap = tap;
        authorizationForLink = !explicitRetry;
        setBusy(R.string.drive_authorizing);
        try {
            linkState.privateUploadIo.execute(() -> {
                DriveSyncNativeRunner.ManualAction captured = null;
                try { captured = DriveSyncNativeRunner.capture(getApplicationContext(), tap); }
                catch (IOException | SecurityException failure) { /* Stale/failed capture never authorizes. */ }
                DriveSyncNativeRunner.ManualAction result = captured;
                linkState.main.post(() -> {
                    if (isFinishing() || isDestroyed() || linkState.pendingTap != tap) {
                        tap.cancel();
                        return;
                    }
                    linkState.pendingTap = null;
                    if (result == null || !tap.current()) {
                        tap.cancel();
                        showIdle(R.string.drive_reconnect_session_lost);
                        return;
                    }
                    linkState.manualAction = result;
                    ready.accept(result);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException unavailable) {
            tap.cancel();
            linkState.pendingTap = null;
            showIdle(R.string.drive_authorization_unavailable);
        }
    }

    private void clearPendingAction() {
        if (linkState.pendingTap != null) linkState.pendingTap.cancel();
        if (linkState.manualAction != null) linkState.manualAction.attempt().cancel();
        linkState.pendingTap = null;
        linkState.manualAction = null;
    }

    private boolean activeAction(DriveSyncNativeRunner.ManualAction action) {
        if (action == null || linkState.manualAction != action || isFinishing() || isDestroyed()) return false;
        if (!action.attempt().currentTap()) {
            showIdle(R.string.drive_reconnect_session_lost);
            return false;
        }
        return true;
    }

    private void markLauncher(DriveSyncNativeRunner.ManualAction action, String kind) {
        if (!activeAction(action) || linkState.pendingLauncherAction != null)
            throw new IllegalStateException("Another Drive authorization is pending");
        linkState.pendingLauncherAction = action;
        linkState.pendingLauncher = kind;
        linkState.pendingLauncherEmail = linkState.selectedAccount == null ? null : linkState.selectedAccount.name;
    }

    private void clearLauncher(DriveSyncNativeRunner.ManualAction action, String kind) {
        if (linkState.pendingLauncherAction == action && kind.equals(linkState.pendingLauncher)) {
            linkState.pendingLauncherAction = null;
            linkState.pendingLauncher = null;
            linkState.pendingLauncherEmail = null;
        }
    }

    private DriveSyncNativeRunner.ManualAction takeLauncher(String kind) {
        DriveSyncNativeRunner.ManualAction action = linkState.pendingLauncherAction;
        if (action == null || !kind.equals(linkState.pendingLauncher)) {
            // Process death loses the in-memory affirmative action; never re-create it from a result.
            if (awaitingConsent && action == null) showIdle(authorizationForLink
                    ? R.string.drive_reconnect_session_lost : R.string.drive_authorization_cancelled);
            return null;
        }
        String launchEmail = linkState.pendingLauncherEmail;
        clearLauncher(action, kind);
        if (!activeAction(action)) {
            if (awaitingConsent && linkState.manualAction == null) showIdle(R.string.drive_authorization_cancelled);
            return null;
        }
        if ("authorization".equals(kind) && (linkState.selectedAccount == null
                || !java.util.Objects.equals(launchEmail, linkState.selectedAccount.name))) {
            showIdle(R.string.drive_authorization_cancelled);
            return null;
        }
        return action;
    }

    private void onAuthorizationResult(int resultCode, Intent data) {
        DriveSyncNativeRunner.ManualAction action = takeLauncher("authorization");
        if (action == null || !awaitingConsent || isFinishing() || isDestroyed()) return;
        awaitingConsent = false;
        if (resultCode != RESULT_OK || data == null) {
            showIdle(R.string.drive_authorization_cancelled);
            return;
        }
        if (!action.explicitRetry() && fileId == null) {
            showIdle(R.string.drive_reconnect_session_lost);
            return;
        }
        try {
            onAuthorized(action, Identity.getAuthorizationClient(requireActivity()).getAuthorizationResultFromIntent(data));
        } catch (ApiException error) {
            showIdle(R.string.drive_authorization_unavailable);
        }
    }

    private void authorizeUpload() {
        if (busy || fileId != null || linkState.review.forVideo(video) != null) return;
        captureAction(true, this::authorizeUploadCaptured);
    }

    private void authorizeUploadCaptured(DriveSyncNativeRunner.ManualAction action) {
        if (!activeAction(action)) { showIdle(R.string.drive_reconnect_session_lost); return; }
        if (video.equals(linkState.uploadVideo) && linkState.uploadSession != null
                && linkState.uploadToken != null) {
            startUpload(action, linkState.uploadToken);
            return;
        }
        String rejected = linkState.rejectedUploadToken;
        if (rejected == null) requestDriveAuthorization(action);
        else {
            setBusy(R.string.drive_authorizing);
            Identity.getAuthorizationClient(requireActivity()).clearToken(ClearTokenRequest.builder().setToken(rejected).build())
                    .addOnSuccessListener(requireActivity(), ignored -> {
                        if (!busy || !activeAction(action)) return;
                        linkState.rejectedUploadToken = null;
                        requestDriveAuthorization(action);
                    }).addOnFailureListener(requireActivity(), error -> {
                        if (activeAction(action)) showIdle(R.string.drive_authorization_unavailable);
                    });
        }
    }

    private void requestDriveAuthorization(DriveSyncNativeRunner.ManualAction action) {
        if (!activeAction(action)) return;
        setBusy(R.string.drive_authorizing);
        authorizationForLink = !action.explicitRetry();
        if (linkState.selectedAccount == null) {
            awaitingConsent = true;
            try {
                markLauncher(action, "account");
                accountPicker.launch(com.google.android.gms.common.AccountPicker.newChooseAccountIntent(
                    new com.google.android.gms.common.AccountPicker.AccountChooserOptions.Builder()
                        .setAllowableAccountsTypes(List.of("com.google")).setAlwaysShowAccountPicker(true).build()));
            } catch (ActivityNotFoundException | IllegalStateException unavailable) {
                clearLauncher(action, "account");
                showIdle(R.string.drive_authorization_unavailable);
            }
            return;
        }
        authorizeSelectedAccount(action);
    }

    private void authorizeSelectedAccount(DriveSyncNativeRunner.ManualAction action) {
        if (!activeAction(action)) return;
        android.accounts.Account selected = linkState.selectedAccount;
        if (selected == null || !action.attempt().allowsEmail(selected.name)) {
            showIdle(R.string.drive_authorization_unavailable); return;
        }
        AuthorizationRequest request = AuthorizationRequest.builder().setAccount(selected)
                .setRequestedScopes(List.of(new Scope(DriveVideoUpload.SCOPE))).build();
        Identity.getAuthorizationClient(requireActivity()).authorize(request)
                .addOnSuccessListener(requireActivity(), result -> {
                    if (!busy || !activeAction(action)) return;
                    if (!selected.equals(linkState.selectedAccount)) {
                        showIdle(R.string.drive_authorization_cancelled);
                        return;
                    }
                    if (result.hasResolution()) {
                        PendingIntent resolution = result.getPendingIntent();
                        if (resolution == null) showIdle(R.string.drive_authorization_unavailable);
                        else {
                            awaitingConsent = true;
                            try {
                                markLauncher(action, "authorization");
                                authorization.launch(new IntentSenderRequest.Builder(resolution).build());
                            } catch (ActivityNotFoundException | IllegalStateException unavailable) {
                                clearLauncher(action, "authorization");
                                showIdle(R.string.drive_authorization_unavailable);
                            }
                        }
                    } else onAuthorized(action, result);
                })
                .addOnFailureListener(requireActivity(), error -> {
                    if (activeAction(action)) showIdle(R.string.drive_authorization_unavailable);
                });
    }

    private void onAuthorized(DriveSyncNativeRunner.ManualAction action, AuthorizationResult result) {
        if (!activeAction(action)) return;
        if (!action.explicitRetry() && fileId == null) {
            showIdle(R.string.drive_reconnect_session_lost);
            return;
        }
        if (linkState.selectedAccount == null || !action.attempt().allowsEmail(linkState.selectedAccount.name)
                || !result.getGrantedScopes().contains(DriveVideoUpload.SCOPE) || result.getAccessToken() == null) {
            showIdle(R.string.drive_authorization_cancelled);
            return;
        }
        startUpload(action, result.getAccessToken());
    }

    private void startUpload(DriveSyncNativeRunner.ManualAction action, String token) {
        if (!activeAction(action)) return;
        linkState.manualAction = null; // hand off this exact object once
        fileId = null;
        accessToken = null;
        linkState.privateReceipt.clear();
        linkState.linkUi.setValue(null);
        linkState.upload(getApplicationContext(), video, label, token, action);
    }

    private void renderPrivateUpload(UploadUi state) {
        if (reconnectUi != null && reconnectUi.active()) return;
        if (isFinishing() || isDestroyed() || !video.equals(linkState.uploadVideo)
                || awaitingConsent || linkState.pendingTap != null || linkState.manualAction != null
                || linkState.disconnectUi.getValue() != null || linkState.review.forVideo(video) != null) return;
        if (state.running()) {
            setBusy(R.string.drive_uploading);
            if (state.percent() >= 0) status.setText(getString(R.string.drive_progress, state.percent()));
            return;
        }
        PrivateDriveReceipt.Completed receipt = linkState.privateReceipt.forVideo(video);
        if (receipt == null) {
            accessToken = null;
            fileId = null;
            showIdle(state.reconnect() ? R.string.drive_upload_reconnect : R.string.drive_upload_failed);
        } else onPrivateUploadReady(receipt.fileId(), receipt.token());
    }

    // Serialize recovery across Activity instances so a second tap cannot reserve
    // another ID while the first worker is committing the same local video.
    private static synchronized String uploadOne(android.content.Context context, String video, String label,
            DriveVideoUpload.Transport transport, LinkState state, String selectedEmail) throws IOException {
        // Preserve the existing native legacy proof signature only. An admitted
        // job cannot acquire a fresh epoch here; it needs the original tap object.
        checkActive(state);
        return DriveSyncOwnership.route(DriveSyncNativeRunner.queue(context), video,
                () -> uploadLegacyUnadmitted(context, video, label, transport, state, selectedEmail),
                admitted -> { throw new IOException("Original admitted Drive action is required"); });
    }

    private static synchronized String uploadOne(android.content.Context context, String video, String label,
            DriveVideoUpload.Transport transport, LinkState state, String selectedEmail,
            DriveSyncNativeRunner.ManualAction action) throws IOException {
        checkActive(state);
        if (action == null) throw new IOException("Original Drive action missing");
        DriveSyncQueue queue = action.queue();
        state.admittedShareBinding = null;
        state.confirmedPermissionFileId = null;
        state.unresolvedPermissionFileId = null;
        return DriveSyncOwnership.route(queue, video,
                () -> {
                    queue.consumeLegacy(action.attempt(), video);
                    return uploadLegacyUnadmitted(context, video, label, transport, state, selectedEmail);
                },
                admitted -> {
                    DriveSyncNativeRunner.ManualReceipt completed = DriveSyncNativeRunner.retry(context, queue,
                            admitted, selectedEmail, transport, action.attempt());
                    checkActive(state);
                    state.admittedShareBinding = completed.binding();
                    // A prior ACL may be unresolved; do not inspect or change it on private upload.
                    if (completed.earlierPermission()) state.unresolvedPermissionFileId = completed.fileId();
                    return completed.fileId();
                });
    }

    /** Caller holds the admission routing lock for this entire legacy operation. */
    private static String uploadLegacyUnadmitted(android.content.Context context, String video, String label,
            DriveVideoUpload.Transport transport, LinkState state, String selectedEmail) throws IOException {
        checkActive(state);
        String owner = DriveUploadJournal.hash(DriveVideoUpload.ownerPermissionId(transport, selectedEmail));
        DriveUploadJournal journal = new DriveUploadJournal(context, video);
        DriveUploadJournal.Entry entry = journal.read();
        java.io.File staged = new java.io.File(context.getNoBackupFilesDir(), "drive-video-" + DriveUploadJournal.hash(video));
        if (entry != null && !entry.owner().equals(owner)) throw new IOException("Select the original Drive account");
        state.confirmedPermissionFileId = null;
        state.unresolvedPermissionFileId = null;
        if (entry != null && entry.complete()) {
            if (!DriveVideoUpload.verifiedComplete(transport, entry.id(), entry.size(), entry.digest(), entry.mime()))
                throw new IOException("Previously confirmed Drive file is unavailable");
            if ("INTENT".equals(entry.permission())) state.unresolvedPermissionFileId = entry.id();
            if ("CONFIRMED".equals(entry.permission())) {
                if ("EXACT".equals(DriveVideoUpload.anyoneState(transport, entry.id())))
                    state.confirmedPermissionFileId = entry.id();
                else {
                    state.unresolvedPermissionFileId = entry.id();
                    persist(journal, entry.withPermission("INTENT"));
                }
            }
            if (staged.exists()) staged.delete();
            return entry.id();
        }
        String mime;
        if (entry == null) {
            mime = context.getContentResolver().getType(Uri.parse(video));
            if (mime == null || !mime.matches("video/[A-Za-z0-9.+-]{1,64}")) throw new IOException("Invalid video type");
            stage(context, Uri.parse(video), staged, state);
        } else {
            mime = entry.mime();
            if (!staged.exists()) {
                String originalMime = context.getContentResolver().getType(Uri.parse(video));
                if (!mime.equals(originalMime)) throw new IOException("Original selected video unavailable");
                stage(context, Uri.parse(video), staged, state);
                if (staged.length() != entry.size() || !entry.digest().equals(fingerprint(staged))) {
                    staged.delete();
                    throw new IOException("Original selected video changed");
                }
            }
        }
        if (!staged.isFile() || staged.length() < 1 || staged.length() > MAX_STAGED_BYTES)
            throw new IOException("Original staged video is unavailable");
        long size = staged.length();
        String digest = fingerprint(staged);
        if (entry == null) {
            checkActive(state);
            entry = new DriveUploadJournal.Entry(owner, digest, size, mime,
                    DriveVideoUpload.generateId(transport), null, false);
            persist(journal, entry);
        } else {
            entry.verify(owner, digest, size, mime);
            if (entry.session() == null && DriveVideoUpload.verifiedComplete(transport, entry.id(), size, digest, mime)) {
                persist(journal, entry.completed());
                staged.delete();
                return entry.id();
            }
        }
        {
            DriveVideoUpload.Session current;
            if (entry.session() == null) {
                checkActive(state);
                try { current = DriveVideoUpload.begin(transport, label, mime, size, entry.id()); }
                catch (DriveVideoUpload.AlreadyExists conflict) {
                    return finishRecovery(transport, journal, entry, entry.id(), staged);
                }
                entry = entry.withSession(current.url().toString());
                persist(journal, entry); // No PUT before the session is durable.
            } else current = new DriveVideoUpload.Session(java.net.URI.create(entry.session()), mime, size);
            state.uploadSession = current;
            try {
                checkActive(state);
                DriveVideoUpload.Progress progress = DriveVideoUpload.query(transport, current);
                if (progress.completed()) return finishRecovery(transport, journal, entry, progress.fileId(), staged);
                long offset = progress.acknowledgedBytes();
                try (InputStream stream = new java.io.FileInputStream(staged)) {
                    skipTo(stream, offset);
                    while (offset < size) {
                        checkActive(state);
                        int count = (int)Math.min(DriveVideoUpload.CHUNK_BYTES, size - offset);
                        byte[] chunk = readExactly(stream, count);
                        progress = DriveVideoUpload.append(transport, current, offset, chunk);
                        if (progress.completed()) return finishRecovery(transport, journal, entry, progress.fileId(), staged);
                        if (progress.acknowledgedBytes() != offset + count) throw new IOException("Interrupted transfer");
                        offset = progress.acknowledgedBytes();
                        final int percent = (int)(offset * 100.0 / size);
                        state.main.post(() -> {
                            if (!state.closed) state.uploadUi.setValue(new UploadUi(true, percent, false));
                        });
                    }
                }
            } catch (DriveVideoUpload.ExpiredSession expired) {
                // A lost final response may actually have created the file. Never
                // allocate another ID, and never expose an unverified receipt.
                if (DriveVideoUpload.verifiedComplete(transport, entry.id(), size, digest, mime)) {
                    persist(journal, entry.completed());
                    staged.delete();
                    return entry.id();
                }
                persist(journal, entry.withSession(null));
                throw expired; // A new explicit tap can retry the same ID only.
            }
            throw new IOException("No upload confirmation");
        }
    }

    private static void checkActive(LinkState state) throws IOException {
        if (state.closed || Thread.currentThread().isInterrupted()) throw new IOException("Transfer cancelled");
    }

    private static void persist(DriveUploadJournal journal, DriveUploadJournal.Entry entry) throws IOException {
        journal.save(entry);
        if (!entry.equals(journal.read())) throw new IOException("Drive recovery write was not confirmed");
    }

    private static String finishRecovery(DriveVideoUpload.Transport transport, DriveUploadJournal journal,
            DriveUploadJournal.Entry entry, String returnedId, java.io.File staged) throws IOException {
        if (!entry.id().equals(returnedId) || !DriveVideoUpload.verifiedComplete(transport, entry.id(),
                entry.size(), entry.digest(), entry.mime())) throw new IOException("Drive upload receipt is not verified");
        persist(journal, entry.completed());
        staged.delete();
        return entry.id();
    }

    private static final long MAX_STAGED_BYTES = 512L * 1024 * 1024;
    private static void stage(android.content.Context context, Uri uri, java.io.File target, LinkState state)
            throws IOException {
        java.io.File temporary = new java.io.File(target.getPath() + ".tmp");
        if (temporary.exists() && !temporary.delete()) throw new IOException("Cannot clean interrupted staging");
        if (target.exists() && !target.delete()) throw new IOException("Cannot replace unbound staging");
        java.io.File[] files = context.getNoBackupFilesDir().listFiles((dir, name) -> name.startsWith("drive-video-"));
        if (files == null) throw new IOException("Cannot measure staging storage");
        long occupied = 0;
        for (java.io.File file : files) occupied = Math.addExact(occupied, file.length());
        long limit = Math.min(MAX_STAGED_BYTES, MAX_STAGED_BYTES * 2 - occupied);
        if (limit < 1) throw new IOException("Drive staging storage is full");
        boolean complete = false;
        try (InputStream source = context.getContentResolver().openInputStream(uri);
             java.io.FileOutputStream output = new java.io.FileOutputStream(temporary)) {
            if (source == null) throw new IOException("Unavailable selected video");
            long copied = 0;
            byte[] buffer = new byte[65536];
            for (int read; (read = source.read(buffer)) != -1;) {
                checkActive(state);
                copied += read;
                if (copied > limit) throw new IOException("Video exceeds bounded staging capacity");
                output.write(buffer, 0, read);
            }
            if (copied < 1) throw new IOException("Empty video");
            output.getFD().sync();
            complete = true;
        } finally {
            if (!complete) temporary.delete();
        }
        if (!temporary.setReadOnly() || !temporary.renameTo(target)) {
            temporary.delete();
            throw new IOException("Cannot publish immutable staging");
        }
    }

    private static String fingerprint(java.io.File staged) throws IOException {
        try (InputStream source = new java.io.FileInputStream(staged)) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            for (int read; (read = source.read(buffer)) != -1;) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Transfer cancelled");
                digest.update(buffer, 0, read);
            }
            return DriveUploadJournal.hex(digest.digest());
        } catch (java.security.GeneralSecurityException missing) {
            throw new IOException("Video fingerprint unavailable");
        }
    }

    private static void skipTo(InputStream stream, long bytes) throws IOException {
        while (bytes > 0) {
            long count = stream.skip(bytes);
            if (count > 0) bytes -= count;
            else if (stream.read() < 0) throw new EOFException();
            else bytes--;
        }
    }

    private static byte[] readExactly(InputStream stream, int size) throws IOException {
        byte[] result = new byte[size];
        for (int offset = 0; offset < size; ) {
            int count = stream.read(result, offset, size - offset);
            if (count <= 0) throw new EOFException();
            offset += count;
        }
        return result;
    }

    private void onPrivateUploadReady(String id, String token) {
        if (isFinishing() || isDestroyed()) return;
        fileId = id;
        accessToken = token;
        linkState.privateReceipt.remember(video, id, token);
        linkState.uploadSession = null;
        showIdle(token == null ? R.string.drive_link_reconnect : R.string.drive_uploaded_private);
    }

    private void confirmSharing() {
        if (busy) return;
        String sharedLink = linkState.review.forVideo(video);
        if (sharedLink != null) {
            showLinkOptions(sharedLink);
            return;
        }
        if (fileId == null) return;
        if (accessToken == null) {
            reconnectDriveForLink(); // A new tap is still required to open public-link confirmation.
            return;
        }
        DriveShareConsent consent = new DriveShareConsent(fileId);
        String consentToken = accessToken;
        String consentEmail = linkState.selectedAccount == null ? null : linkState.selectedAccount.name;
        DriveSyncQueue.ShareBinding consentBinding = linkState.admittedShareBinding;
        boolean unresolved = fileId.equals(linkState.unresolvedPermissionFileId);
        boolean readOnly = unresolved || fileId.equals(linkState.confirmedPermissionFileId);
        int action = unresolved ? R.string.drive_check_link : R.string.drive_create_link;
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(requireActivity()).setTitle(action)
                .setMessage(reviewMessage(getString(unresolved ? R.string.drive_check_link_confirmation
                        : readOnly ? R.string.drive_read_link_confirmation : R.string.drive_anyone_confirmation)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(action, (d, w) -> consent.confirmFor(fileId, () -> {
                    String currentEmail = linkState.selectedAccount == null ? null : linkState.selectedAccount.name;
                    if (isFinishing() || isDestroyed()) return;
                    if (!java.util.Objects.equals(consentToken, accessToken)
                            || !java.util.Objects.equals(consentEmail, currentEmail)
                            || consentBinding != linkState.admittedShareBinding) {
                        showIdle(R.string.drive_link_reconnect);
                        return;
                    }
                    makeLink(!readOnly, consentToken, consentEmail, consentBinding);
                }))
                .show();
        activeShareConfirmation = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeShareConfirmation == dialog) activeShareConfirmation = null;
        });
    }

    private void reconnectDriveForLink() {
        captureAction(false, this::reconnectDriveForLinkCaptured);
    }

    private void reconnectDriveForLinkCaptured(DriveSyncNativeRunner.ManualAction action) {
        if (!activeAction(action)) { showIdle(R.string.drive_reconnect_session_lost); return; }
        String rejected = linkState.rejectedLinkToken;
        if (rejected == null) {
            requestDriveAuthorization(action);
            return;
        }
        setBusy(R.string.drive_authorizing);
        Identity.getAuthorizationClient(requireActivity())
                .clearToken(ClearTokenRequest.builder().setToken(rejected).build())
                .addOnSuccessListener(requireActivity(), ignored -> {
                    if (!busy || !activeAction(action)) return;
                    linkState.rejectedLinkToken = null;
                    requestDriveAuthorization(action);
                })
                .addOnFailureListener(requireActivity(), ignored -> {
                    if (activeAction(action)) showIdle(R.string.drive_authorization_unavailable);
                });
    }

    private void makeLink(boolean allowGrant, String consentToken, String selectedEmail,
            DriveSyncQueue.ShareBinding binding) {
        String id = fileId;
        DriveHttpTransport transport = new DriveHttpTransport(consentToken);
        linkState.confirmedPermissionFileId = null;
        linkState.createLink(video, () -> verifiedShare(getApplicationContext(), video, id, selectedEmail, transport,
                allowGrant, binding, pending -> linkState.unresolvedPermissionFileId = pending, confirmed -> {
                    linkState.confirmedPermissionFileId = confirmed;
                    linkState.unresolvedPermissionFileId = null;
                }));
    }

    private static synchronized String verifiedShare(android.content.Context context, String video, String id,
            String selectedEmail, DriveVideoUpload.Transport transport) throws IOException {
        return verifiedShare(context, video, id, selectedEmail, transport, true, ignored -> {}, ignored -> {});
    }

    private static synchronized String verifiedShare(android.content.Context context, String video, String id,
            String selectedEmail, DriveVideoUpload.Transport transport, boolean allowGrant,
            java.util.function.Consumer<String> uncertainty, java.util.function.Consumer<String> confirmation) throws IOException {
        return verifiedShare(context, video, id, selectedEmail, transport, allowGrant, null, uncertainty, confirmation);
    }

    private static synchronized String verifiedShare(android.content.Context context, String video, String id,
            String selectedEmail, DriveVideoUpload.Transport transport, boolean allowGrant, DriveSyncQueue.ShareBinding binding,
            java.util.function.Consumer<String> uncertainty, java.util.function.Consumer<String> confirmation) throws IOException {
        DriveSyncQueue queue = DriveSyncNativeRunner.queue(context);
        return DriveSyncOwnership.route(queue, video,
                () -> verifyExplicitShare(context, video, id, selectedEmail, transport, allowGrant, uncertainty, confirmation),
                admitted -> {
                    if (binding == null) throw new IOException("Reconnect the original admitted upload before sharing");
                    return verifyExplicitShare(context, video, id, selectedEmail,
                            binding.guarded(video, id, allowGrant), allowGrant, uncertainty, confirmation);
                });
    }

    private static String verifyExplicitShare(android.content.Context context, String video, String id,
            String selectedEmail, DriveVideoUpload.Transport transport, boolean allowGrant,
            java.util.function.Consumer<String> uncertainty, java.util.function.Consumer<String> confirmation) throws IOException {
        DriveUploadJournal journal = new DriveUploadJournal(context, video);
        DriveUploadJournal.Entry entry = journal.read();
        String owner = DriveUploadJournal.hash(DriveVideoUpload.ownerPermissionId(transport, selectedEmail));
        if (entry == null || !entry.complete() || !entry.id().equals(id) || !entry.owner().equals(owner)
                || !DriveVideoUpload.verifiedComplete(transport, id, entry.size(), entry.digest(), entry.mime()))
            throw new IOException("Drive account or file no longer matches the upload");
        if (!"NONE".equals(entry.permission())) uncertainty.accept(id);
        String permission = DriveVideoUpload.anyoneState(transport, id);
        if ("ABSENT".equals(permission)) {
            if (!"NONE".equals(entry.permission())) {
                if ("CONFIRMED".equals(entry.permission())) persist(journal, entry.withPermission("INTENT"));
                throw new IOException("Prior permission action is unresolved or revoked");
            }
            if (!allowGrant) throw new IOException("Read-only link check cannot grant permission");
            entry = entry.withPermission("INTENT");
            uncertainty.accept(id);
            persist(journal, entry); // Never repeat an ambiguous permission POST.
            DriveVideoUpload.grantViewPermission(transport, id);
            permission = DriveVideoUpload.anyoneState(transport, id);
        }
        if (!"EXACT".equals(permission)) throw new IOException("Viewing permission not confirmed");
        persist(journal, entry.withPermission("CONFIRMED"));
        confirmation.accept(id);
        return DriveVideoUpload.confirmedViewingLink(transport, id).toString();
    }

    private void renderLinkCreation(LinkUi state) {
        if (reconnectUi != null && reconnectUi.active()) return;
        if (state == null || isFinishing() || isDestroyed() || !video.equals(state.video())
                || linkState.pendingTap != null || linkState.manualAction != null || linkState.disconnectUi.getValue() != null) return;
        if (state.running()) {
            setBusy(R.string.drive_creating_link);
            return;
        }
        if (state.reconnect()) {
            accessToken = null;
            if (!awaitingConsent) showIdle(R.string.drive_link_reconnect);
            return;
        }
        String link = linkState.review.forVideo(video);
        showIdle(link == null ? R.string.drive_link_failed : R.string.drive_link_ready);
        if (link != null && state.openOptions()) {
            linkState.linkUi.setValue(new LinkUi(video, false, false, false));
            onSharedLinkReady(link);
        }
    }

    private androidx.appcompat.app.AlertDialog onSharedLinkReady(String link) {
        if (isFinishing() || isDestroyed()) return null;
        linkState.review.remember(video, link);
        showIdle(R.string.drive_link_ready);
        return showLinkOptions(link);
    }

    private androidx.appcompat.app.AlertDialog showLinkOptions(String link) {
        MaterialAlertDialogBuilder options = new MaterialAlertDialogBuilder(requireActivity());
        options.setTitle(R.string.drive_link_ready).setMessage(reviewMessage(
                android.text.BidiFormatter.getInstance().unicodeWrap(link, android.text.TextDirectionHeuristics.LTR)))
                .setPositiveButton(R.string.drive_share_link, (d, w) -> shareReviewedLink(link))
                .setNegativeButton(android.R.string.cancel, null);
        MaterialButton copy = new MaterialButton(requireActivity());
        copy.setText(R.string.drive_copy_link);
        LinearLayout actions = new LinearLayout(requireActivity());
        int inset = Math.round(24 * getResources().getDisplayMetrics().density);
        actions.setPaddingRelative(inset, 0, inset, 0);
        actions.addView(copy);
        options.setView(actions);
        if (qrItem != null && !qrItem.isBlank()) {
            options.setNeutralButton(R.string.drive_use_for_qr, (d, w) -> confirmQr(link));
        } else if (queueItem != null && !queueItem.isBlank()) {
            // Regular queue item (issue #220): return the confirmed link
            // to the queue; no QR publication is involved.
            options.setNeutralButton(R.string.drive_use_for_queue, (d, w) -> confirmQueue(link));
        }
        androidx.appcompat.app.AlertDialog dialog = options.show();
        copy.setOnClickListener(v -> {
            if (copyReviewedLink(link)) dialog.dismiss();
        });
        return dialog;
    }

    private boolean copyReviewedLink(String link) {
        String confirmed = linkState.review.forVideo(video);
        if (!link.equals(confirmed) || isFinishing() || isDestroyed()) return false;
        ClipboardManager clipboard = requireActivity().getSystemService(ClipboardManager.class);
        if (clipboard == null) return false;
        ClipData content = ClipData.newPlainText(getString(R.string.drive_share_link), confirmed);
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            content.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(content);
        showIdle(R.string.drive_link_copied);
        return true;
    }

    private String reviewMessage(String detail) {
        return getString(R.string.drive_review_video, android.text.BidiFormatter.getInstance().unicodeWrap(label))
                + "\n\n" + detail;
    }

    private void shareReviewedLink(String link) {
        String confirmed = linkState.review.forVideo(video);
        if (!link.equals(confirmed) || isFinishing() || isDestroyed()) return;
        Intent shareLink = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, confirmed);
        try {
            startActivity(Intent.createChooser(shareLink, getString(R.string.drive_share_link)));
        } catch (ActivityNotFoundException unavailable) {
            showIdle(R.string.drive_share_link_unavailable);
        }
    }

    private String confirmMessage(int base) {
        String message = getString(base);
        return new SetupState(requireActivity()).museConnected()
                ? message + "\n\n" + getString(R.string.drive_muse_transfer_note)
                : message;
    }

    /**
     * Automatic Muse queue transfer (#57): with Muse connected, save the
     * ready queue privately in the owner's Drive before returning the
     * link, using this session's already-authorized drive.file token.
     * A transfer failure never blocks the link itself.
     */
    private void finishWithTransfer(String confirmed, Intent result) {
        if (!new SetupState(requireActivity()).museConnected() || accessToken == null) {
            setResult(RESULT_OK, result);
            finish();
            return new Dialog(requireActivity());
        }
        String token = accessToken;
        setBusy(R.string.drive_link_ready);
        linkState.privateUploadIo.execute(() -> {
            boolean saved;
            try {
                long now = System.currentTimeMillis();
                String json = DeliveryHandoff.transferJson(
                        new DeliveryStore(requireActivity()).read(), video, confirmed, now);
                DriveQueueTransfer.upload(new DriveHttpTransport(token), json, now);
                saved = true;
            } catch (IOException | RuntimeException e) {
                saved = false;
            }
            boolean ok = saved;
            linkState.main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!ok) {
                    showIdle(R.string.drive_muse_transfer_failed);
                    return;
                }
                setResult(RESULT_OK, result);
                finish();
            });
        });
    }

    private void confirmQr(String link) {
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.drive_use_for_qr)
                .setMessage(confirmMessage(R.string.drive_qr_confirmation))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.drive_use_for_qr, (d,w) -> {
                    String confirmed = linkState.review.forVideo(video);
                    if (qrItem == null || !link.equals(confirmed)) {
                        showIdle(R.string.drive_qr_unavailable);
                        return;
                    }
                    finishWithTransfer(confirmed, new Intent().putExtra("qrItem", qrItem)
                            .putExtra(VIDEO, video).putExtra("confirmedDriveLink", confirmed));
                }).show();
    }

    private void confirmQueue(String link) {
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.drive_use_for_queue)
                .setMessage(confirmMessage(R.string.drive_queue_confirmation))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.drive_use_for_queue, (d, w) -> {
                    String confirmed = linkState.review.forVideo(video);
                    if (queueItem == null || !link.equals(confirmed)) {
                        showIdle(R.string.drive_queue_unavailable);
                        return;
                    }
                    finishWithTransfer(confirmed, new Intent().putExtra("queueItem", queueItem)
                            .putExtra(VIDEO, video).putExtra("confirmedDriveLink", confirmed));
                }).show();
    }

    private void discardLocalCopy() {
        if (busy) return;
        setBusy(R.string.drive_discard_local_copy);
        linkState.privateUploadIo.execute(() -> {
            boolean removed;
            try { removed = removeLocalStage(getApplicationContext(), video); }
            catch (IOException | SecurityException e) { removed = false; }
            boolean success = removed;
            linkState.main.post(() -> {
                if (!isFinishing() && !isDestroyed())
                    showIdle(success ? R.string.drive_local_copy_removed : R.string.drive_upload_failed);
            });
        });
    }

    // Same monitor as upload/share: no provider writes and no original media deletion.
    // Preserve the encrypted reserved ID even if the remote create outcome is ambiguous.
    private static synchronized boolean removeLocalStage(android.content.Context context, String video) throws IOException {
        String key = DriveUploadJournal.hash(video);
        java.io.File stage = new java.io.File(context.getNoBackupFilesDir(), "drive-video-" + key);
        java.io.File temporary = new java.io.File(stage.getPath() + ".tmp");
        return DriveSyncOwnership.cleanup(DriveSyncNativeRunner.queue(context), video,
                () -> (!temporary.exists() || temporary.delete()) && (!stage.exists() || stage.delete()));
    }

    private void renderDisconnect(DisconnectUi result) {
        if (result == null || isFinishing() || isDestroyed()) return;
        if (result.running()) { setBusy(R.string.drive_disconnect); return; }
        linkState.disconnectUi.setValue(null);
        if (!result.confirmed()) { showIdle(R.string.drive_upload_failed); return; }
        accessToken = null;
        fileId = null;
        linkState.uploadToken = null;
        linkState.uploadSession = null;
        linkState.privateReceipt.clear();
        linkState.admittedShareBinding = null;
        linkState.review = new DriveLinkReview();
        linkState.confirmedPermissionFileId = null;
        linkState.unresolvedPermissionFileId = null;
        linkState.selectedAccount = null;
        accountLabel.setText("");
        linkState.linkUi.setValue(null);
        showIdle(R.string.drive_disconnected);
    }

    private void setBusy(int message) {
        busy = true;
        status.setText(message);
        upload.setEnabled(false);
        share.setEnabled(false);
        disconnect.setEnabled(false);
        discard.setEnabled(false);
        if (reconnectUi != null) reconnectUi.updateButton();
    }

    private void reconnectFinished(int message) {
        // Reconnect authorizes connection only. Do not reuse any previous transfer credential.
        accessToken = null;
        linkState.uploadToken = null;
        linkState.uploadSession = null;
        linkState.admittedShareBinding = null;
        linkState.privateReceipt.expireToken(video);
        linkState.selectedAccount = null;
        accountLabel.setText("");
        showIdle(message);
    }

    private void showIdle(int message) {
        if (isFinishing() || isDestroyed()) return;
        awaitingConsent = false;
        authorizationForLink = false;
        clearPendingAction();
        busy = false;
        boolean alreadyShared = linkState.review.forVideo(video) != null;
        // A successful permission write and a successful metadata read are separate.
        boolean linkUnavailable = !alreadyShared && fileId != null && fileId.equals(linkState.confirmedPermissionFileId);
        boolean permissionUnresolved = !alreadyShared && fileId != null && fileId.equals(linkState.unresolvedPermissionFileId);
        boolean showPermissionStatus = message == R.string.drive_uploaded_private || message == R.string.drive_link_failed;
        int truthful = showPermissionStatus && linkUnavailable ? R.string.drive_viewing_enabled_link_missing
                : showPermissionStatus && permissionUnresolved ? R.string.drive_permission_unresolved : message;
        status.setText(truthful);
        if (reconnectUi != null) reconnectUi.refresh();
        renderIdleButtons();
    }

    private void renderIdleButtons() {
        if (isFinishing() || isDestroyed() || linkState == null) return;
        boolean alreadyShared = linkState.review.forVideo(video) != null;
        boolean permissionUnresolved = !alreadyShared && fileId != null && fileId.equals(linkState.unresolvedPermissionFileId);
        boolean awaitingResult = busy || linkState.pendingLauncherAction != null || linkState.disconnectUi.getValue() != null;
        boolean held = reconnectUi != null && reconnectUi.blocksManual();
        upload.setEnabled(!awaitingResult && !held && fileId == null && !alreadyShared);
        disconnect.setEnabled(!awaitingResult);
        discard.setEnabled(!awaitingResult && !held);
        upload.setText(linkState.uploadSession == null ? R.string.drive_upload_private : R.string.drive_resume_upload);
        share.setText(alreadyShared ? R.string.drive_link_options
                : fileId != null && accessToken == null ? R.string.drive_reconnect
                : permissionUnresolved ? R.string.drive_check_link : R.string.drive_create_link);
        share.setEnabled(!awaitingResult && !held && (alreadyShared || fileId != null));
        if (reconnectUi != null) reconnectUi.updateButton();
    }

    @Override public void onDestroy() {
        if (reconnectUi != null) reconnectUi.close();
        if (linkState != null) {
            // No worker capture is resurrected after rotation; only a launched
            // Android result may retain its exact in-memory action in the ViewModel.
            if (linkState.pendingTap != null) {
                linkState.pendingTap.cancel();
                linkState.pendingTap = null;
            }
            if (isFinishing() || linkState.pendingLauncherAction != linkState.manualAction) {
                if (linkState.manualAction != null) linkState.manualAction.attempt().cancel();
                linkState.manualAction = null;
            }
        }
        busy = false;
        accessToken = null;
        super.onDestroy();
    }
}
