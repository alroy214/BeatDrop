package com.alroy.beatdrop;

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
public final class DriveDeliveryActivity extends AppCompatActivity {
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
        final PrivateDriveReceipt privateReceipt = new PrivateDriveReceipt();
        final MutableLiveData<UploadUi> uploadUi = new MutableLiveData<>();
        final MutableLiveData<LinkUi> linkUi = new MutableLiveData<>();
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

        void upload(android.content.Context context, String video, String label, String token) {
            upload(video, token, () ->
                    uploadOne(context, video, label, new DriveHttpTransport(token), this, selectedAccount == null ? null : selectedAccount.name));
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

    private boolean busy;
    private boolean awaitingConsent;
    private boolean authorizationForLink;
    private static final String AWAITING_CONSENT = "awaiting_drive_consent";
    private static final String AWAITING_LINK_CONSENT = "awaiting_drive_link_consent";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        video = getIntent().getStringExtra(VIDEO);
        label = getIntent().getStringExtra(LABEL);
        qrItem = getIntent().getStringExtra("qrItem");
        queueItem = getIntent().getStringExtra("queueItem");
        if (!VideoAttachment.isLocalVideo(video)) {
            finish();
            return;
        }
        if (label == null || label.isBlank()) label = getString(R.string.unnamed_video);

        accountPicker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (!awaitingConsent || isFinishing() || isDestroyed()) return;
            awaitingConsent = false;
            Intent data = result.getData();
            String name = data == null ? null : data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME);
            String type = data == null ? null : data.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_TYPE);
            if (result.getResultCode() != RESULT_OK || name == null || name.isBlank() || !"com.google".equals(type)) {
                showIdle(R.string.drive_authorization_cancelled);
                return;
            }
            linkState.selectedAccount = new android.accounts.Account(name, type);
            accountLabel.setText(name);
            authorizeSelectedAccount();
        });
        authorization = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(),
                result -> onAuthorizationResult(result.getResultCode(), result.getData()));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(this);
        title.setText(R.string.drive_delivery_title);
        panel.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText(label);
        panel.addView(subtitle);
        accountLabel = new TextView(this);
        panel.addView(accountLabel);
        status = new TextView(this);
        status.setText(R.string.drive_private_explainer);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(status);
        upload = new MaterialButton(this);
        upload.setText(R.string.drive_upload_private);
        upload.setOnClickListener(v -> authorizeUpload());
        panel.addView(upload);
        share = new MaterialButton(this);
        share.setText(R.string.drive_create_link);
        share.setEnabled(false);
        share.setOnClickListener(v -> confirmSharing());
        panel.addView(share);
        Button disconnect = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        disconnect.setText(R.string.drive_disconnect);
        disconnect.setAllCaps(false);
        disconnect.setOnClickListener(v -> {
            // Do not race a consent/upload/link operation. Durable encrypted recovery
            // remains, but it cannot be used until the same Drive account authorizes.
            if (busy) return;
            accessToken = null;
            fileId = null;
            linkState.uploadToken = null;
            linkState.uploadSession = null;
            linkState.privateReceipt.clear();
            linkState.review = new DriveLinkReview();
            linkState.confirmedPermissionFileId = null;
            linkState.unresolvedPermissionFileId = null;
            linkState.selectedAccount = null;
            accountLabel.setText("");
            linkState.linkUi.setValue(null);
            showIdle(R.string.drive_disconnected);
        });
        panel.addView(disconnect);
        Button discard = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        discard.setText(R.string.drive_discard_local_copy);
        discard.setOnClickListener(v -> {
            if (busy) return;
            new MaterialAlertDialogBuilder(this).setTitle(R.string.drive_discard_local_copy)
                    .setMessage(R.string.drive_discard_local_copy_note)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.drive_discard_local_copy, (d,w) -> discardLocalCopy())
                    .show();
        });
        panel.addView(discard);
        Button done = new MaterialButton(this);
        done.setText(android.R.string.cancel);
        done.setOnClickListener(v -> finish());
        panel.addView(done);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(panel, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        MaterialUi.dialog(this).setView(root).setOnDismissListener(d -> finish()).show();
        linkState = new ViewModelProvider(this).get(LinkState.class);
        if (linkState.selectedAccount != null) accountLabel.setText(linkState.selectedAccount.name);
        PrivateDriveReceipt.Completed previous = linkState.privateReceipt.forVideo(video);
        if (linkState.review.forVideo(video) != null) {
            showIdle(R.string.drive_link_ready);
        } else if (previous != null) {
            fileId = previous.fileId();
            accessToken = previous.token();
            showIdle(accessToken == null ? R.string.drive_link_reconnect : R.string.drive_uploaded_private);
        }
        if (saved != null && saved.getBoolean(AWAITING_CONSENT)) {
            awaitingConsent = true;
            authorizationForLink = saved.getBoolean(AWAITING_LINK_CONSENT);
            setBusy(R.string.drive_authorizing);
        }
        linkState.uploadUi.observe(this, this::renderPrivateUpload);
        linkState.linkUi.observe(this, this::renderLinkCreation);
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // Save only the pending user interaction, not tokens or file/link details.
        outState.putBoolean(AWAITING_CONSENT, awaitingConsent);
        outState.putBoolean(AWAITING_LINK_CONSENT, awaitingConsent && authorizationForLink);
    }

    private void onAuthorizationResult(int resultCode, Intent data) {
        if (!awaitingConsent || isFinishing() || isDestroyed()) return;
        awaitingConsent = false;
        if (resultCode != RESULT_OK || data == null) {
            showIdle(R.string.drive_authorization_cancelled);
            return;
        }
        if (authorizationForLink && fileId == null) {
            showIdle(R.string.drive_reconnect_session_lost);
            return;
        }
        try {
            onAuthorized(Identity.getAuthorizationClient(this)
                    .getAuthorizationResultFromIntent(data));
        } catch (ApiException error) {
            showIdle(R.string.drive_authorization_unavailable);
        }
    }

    private void authorizeUpload() {
        if (busy || fileId != null || linkState.review.forVideo(video) != null) return;
        // A resumable session remains bound to the authorization that started it.
        if (video.equals(linkState.uploadVideo) && linkState.uploadSession != null
                && linkState.uploadToken != null) {
            startUpload(linkState.uploadToken);
            return;
        }
        String rejected = linkState.rejectedUploadToken;
        if (rejected == null) requestDriveAuthorization(false);
        else {
            setBusy(R.string.drive_authorizing);
            Identity.getAuthorizationClient(this).clearToken(ClearTokenRequest.builder().setToken(rejected).build())
                    .addOnSuccessListener(this, ignored -> {
                        if (!busy || isFinishing() || isDestroyed()) return;
                        linkState.rejectedUploadToken = null;
                        requestDriveAuthorization(false);
                    }).addOnFailureListener(this, error -> showIdle(R.string.drive_authorization_unavailable));
        }
    }

    private void requestDriveAuthorization(boolean forLink) {
        setBusy(R.string.drive_authorizing);
        authorizationForLink = forLink;
        if (linkState.selectedAccount == null) {
            awaitingConsent = true;
            try {
                accountPicker.launch(com.google.android.gms.common.AccountPicker.newChooseAccountIntent(
                    new com.google.android.gms.common.AccountPicker.AccountChooserOptions.Builder()
                        .setAllowableAccountsTypes(List.of("com.google")).setAlwaysShowAccountPicker(true).build()));
            } catch (ActivityNotFoundException | IllegalStateException unavailable) {
                showIdle(R.string.drive_authorization_unavailable);
            }
            return;
        }
        authorizeSelectedAccount();
    }

    private void authorizeSelectedAccount() {
        if (linkState.selectedAccount == null) { showIdle(R.string.drive_authorization_unavailable); return; }
        AuthorizationRequest request = AuthorizationRequest.builder().setAccount(linkState.selectedAccount)
                .setRequestedScopes(List.of(new Scope(DriveVideoUpload.SCOPE))).build();
        Identity.getAuthorizationClient(this).authorize(request)
                .addOnSuccessListener(this, result -> {
                    if (!busy || isFinishing() || isDestroyed()) return;
                    if (result.hasResolution()) {
                        PendingIntent resolution = result.getPendingIntent();
                        if (resolution == null) showIdle(R.string.drive_authorization_unavailable);
                        else {
                            awaitingConsent = true;
                            try {
                                authorization.launch(new IntentSenderRequest.Builder(resolution).build());
                            } catch (ActivityNotFoundException | IllegalStateException unavailable) {
                                showIdle(R.string.drive_authorization_unavailable);
                            }
                        }
                    } else onAuthorized(result);
                })
                .addOnFailureListener(this, error -> showIdle(R.string.drive_authorization_unavailable));
    }

    private void onAuthorized(AuthorizationResult result) {
        if (authorizationForLink && fileId == null) {
            showIdle(R.string.drive_reconnect_session_lost);
            return;
        }
        if (linkState.selectedAccount == null || !result.getGrantedScopes().contains(DriveVideoUpload.SCOPE) || result.getAccessToken() == null) {
            showIdle(R.string.drive_authorization_cancelled);
            return;
        }
        // A refreshed token alone never restores an old receipt: recover through
        // the durable journal with an exact provider account and file verification.
        startUpload(result.getAccessToken());
    }

    private void startUpload(String token) {
        fileId = null;
        accessToken = null;
        linkState.privateReceipt.clear();
        linkState.linkUi.setValue(null);
        linkState.upload(getApplicationContext(), video, label, token);
    }

    private void renderPrivateUpload(UploadUi state) {
        if (isFinishing() || isDestroyed() || !video.equals(linkState.uploadVideo)
                || awaitingConsent || linkState.review.forVideo(video) != null) return;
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
        boolean unresolved = fileId.equals(linkState.unresolvedPermissionFileId);
        boolean readOnly = unresolved || fileId.equals(linkState.confirmedPermissionFileId);
        int action = unresolved ? R.string.drive_check_link : R.string.drive_create_link;
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this).setTitle(action)
                .setMessage(reviewMessage(getString(unresolved ? R.string.drive_check_link_confirmation
                        : readOnly ? R.string.drive_read_link_confirmation : R.string.drive_anyone_confirmation)))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(action, (d, w) -> consent.confirmFor(fileId, () -> makeLink(!readOnly)))
                .show();
        activeShareConfirmation = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeShareConfirmation == dialog) activeShareConfirmation = null;
        });
    }

    private void reconnectDriveForLink() {
        String rejected = linkState.rejectedLinkToken;
        if (rejected == null) {
            requestDriveAuthorization(true);
            return;
        }
        setBusy(R.string.drive_authorizing);
        Identity.getAuthorizationClient(this)
                .clearToken(ClearTokenRequest.builder().setToken(rejected).build())
                .addOnSuccessListener(this, ignored -> {
                    if (!busy || isFinishing() || isDestroyed()) return;
                    linkState.rejectedLinkToken = null;
                    requestDriveAuthorization(true);
                })
                .addOnFailureListener(this, ignored -> showIdle(R.string.drive_authorization_unavailable));
    }

    private void makeLink(boolean allowGrant) {
        String id = fileId;
        DriveHttpTransport transport = new DriveHttpTransport(accessToken);
        String selectedEmail = linkState.selectedAccount == null ? null : linkState.selectedAccount.name;
        linkState.confirmedPermissionFileId = null;
        linkState.createLink(video, () -> verifiedShare(getApplicationContext(), video, id, selectedEmail, transport,
                allowGrant, pending -> linkState.unresolvedPermissionFileId = pending, confirmed -> {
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
        if (state == null || isFinishing() || isDestroyed() || !video.equals(state.video())) return;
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
        MaterialAlertDialogBuilder options = new MaterialAlertDialogBuilder(this);
        options.setTitle(R.string.drive_link_ready).setMessage(reviewMessage(
                android.text.BidiFormatter.getInstance().unicodeWrap(link, android.text.TextDirectionHeuristics.LTR)))
                .setPositiveButton(R.string.drive_share_link, (d, w) -> shareReviewedLink(link))
                .setNegativeButton(android.R.string.cancel, null);
        MaterialButton copy = new MaterialButton(this);
        copy.setText(R.string.drive_copy_link);
        LinearLayout actions = new LinearLayout(this);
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
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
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
        return new SetupState(this).museConnected()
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
        if (!new SetupState(this).museConnected() || accessToken == null) {
            setResult(RESULT_OK, result);
            finish();
            return;
        }
        String token = accessToken;
        setBusy(R.string.drive_link_ready);
        linkState.privateUploadIo.execute(() -> {
            boolean saved;
            try {
                long now = System.currentTimeMillis();
                String json = DeliveryHandoff.transferJson(
                        new DeliveryStore(this).read(), video, confirmed, now);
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
        new MaterialAlertDialogBuilder(this).setTitle(R.string.drive_use_for_qr)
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
        new MaterialAlertDialogBuilder(this).setTitle(R.string.drive_use_for_queue)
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
        return (!temporary.exists() || temporary.delete()) && (!stage.exists() || stage.delete());
    }

    private void setBusy(int message) {
        busy = true;
        status.setText(message);
        upload.setEnabled(false);
        share.setEnabled(false);
    }

    private void showIdle(int message) {
        if (isFinishing() || isDestroyed()) return;
        awaitingConsent = false;
        authorizationForLink = false;
        busy = false;
        boolean alreadyShared = linkState.review.forVideo(video) != null;
        // A successful permission write and a successful metadata read are separate.
        boolean linkUnavailable = !alreadyShared && fileId != null && fileId.equals(linkState.confirmedPermissionFileId);
        boolean permissionUnresolved = !alreadyShared && fileId != null && fileId.equals(linkState.unresolvedPermissionFileId);
        boolean showPermissionStatus = message == R.string.drive_uploaded_private || message == R.string.drive_link_failed;
        int truthful = showPermissionStatus && linkUnavailable ? R.string.drive_viewing_enabled_link_missing
                : showPermissionStatus && permissionUnresolved ? R.string.drive_permission_unresolved : message;
        status.setText(truthful);
        upload.setEnabled(fileId == null && !alreadyShared);
        upload.setText(linkState.uploadSession == null ? R.string.drive_upload_private : R.string.drive_resume_upload);
        share.setText(alreadyShared ? R.string.drive_link_options
                : fileId != null && accessToken == null ? R.string.drive_reconnect
                : permissionUnresolved ? R.string.drive_check_link : R.string.drive_create_link);
        share.setEnabled(alreadyShared || fileId != null);
    }

    @Override protected void onDestroy() {
        busy = false;
        accessToken = null;
        super.onDestroy();
    }
}
