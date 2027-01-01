package com.alroy.beatdrop;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.ActivityResultRegistry;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.AccountPicker;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.Scope;
import com.google.android.material.button.MaterialButton;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Consumer;
import com.alroy.beatdrop.DriveReconnectUiLifecycle.Phase;

/** Activity-owned, explicit connection-only lane. No upload, share, provider resolution
 * outside the user's tap, background callback, persistent token or saved-state attempt. */
final class DriveReconnectOnlyUi implements AutoCloseable {
    private static final class Flow {
        final DriveSyncQueue.ReconnectOffer offer;
        final String key = UUID.randomUUID().toString();
        Phase phase = Phase.CAPTURE;
        DriveReconnectUiLifecycle.Deferred deferred;
        volatile boolean wireAllowed;
        DriveSyncQueue queue;
        DriveSyncQueue.ReconnectAttempt attempt;
        Account selected;
        ActivityResultLauncher<Intent> picker;
        ActivityResultLauncher<IntentSenderRequest> resolution;
        Flow(DriveSyncQueue.ReconnectOffer offer) { this.offer = offer; }
        void cancel() {
            wireAllowed = false;
            offer.cancel();
            if (deferred != null) { deferred.cancel(); deferred = null; }
            if (picker != null) { picker.unregister(); picker = null; }
            if (resolution != null) { resolution.unregister(); resolution = null; }
            selected = null;
        }
    }

    // Test-only constructor can substitute external boundaries. The ordinary constructor
    // always uses the actual Activity registry and exact existing Google authorization.
    interface Grant {
        boolean hasResolution();
        android.app.PendingIntent resolution();
        List<String> scopes();
        String token();
    }
    interface AuthorizationPort {
        void authorize(Account account, Consumer<Grant> success, Runnable failed, Runnable canceled);
        Grant decode(Intent data) throws ApiException;
        DriveVideoUpload.Transport transport(String token);
    }
    private static final class PlatformAuthorization implements AuthorizationPort {
        private final AppCompatActivity activity;
        PlatformAuthorization(AppCompatActivity activity) { this.activity = activity; }
        private static Grant wrap(AuthorizationResult result) {
            if (result == null) return null;
            // Lazy projection: no token extraction before the helper's foreground admission.
            return new Grant() {
                public boolean hasResolution() { return result.hasResolution(); }
                public android.app.PendingIntent resolution() { return result.getPendingIntent(); }
                public List<String> scopes() { return result.getGrantedScopes(); }
                public String token() { return result.getAccessToken(); }
            };
        }
        public void authorize(Account account, Consumer<Grant> success, Runnable failed, Runnable canceled) {
            AuthorizationRequest request = AuthorizationRequest.builder().setAccount(account)
                    .setRequestedScopes(List.of(new Scope(DriveVideoUpload.SCOPE))).build();
            Identity.getAuthorizationClient(activity).authorize(request)
                    .addOnSuccessListener(result -> success.accept(wrap(result)))
                    .addOnFailureListener(error -> failed.run())
                    .addOnCanceledListener(canceled::run);
        }
        public Grant decode(Intent data) throws ApiException {
            return wrap(Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data));
        }
        public DriveVideoUpload.Transport transport(String token) { return new DriveHttpTransport(token); }
    }

    private final AppCompatActivity activity;
    private final ActivityResultRegistry registry;
    private final AuthorizationPort authorizationPort;
    private final Context context;
    private final String video;
    private final Executor io;
    private final BooleanSupplier allowed;
    private final Runnable started, changed;
    private final IntConsumer finished;
    private final TextView detail;
    private final MaterialButton button;
    private DriveSyncQueue.ReconnectStatus status;
    private Flow flow;
    private long readGeneration;
    private boolean closed;
    private boolean seenResume;
    private final DriveReconnectUiLifecycle lifecycle = new DriveReconnectUiLifecycle();
    private final DefaultLifecycleObserver lifecycleObserver = new DefaultLifecycleObserver() {
        @Override public void onResume(LifecycleOwner owner) {
            if (closed) return;
            lifecycle.resume();
            boolean returning = seenResume;
            seenResume = true;
            Flow f = flow;
            if (f != null) resumeDeferred(f);
            else if (returning && status != null) refresh();
            updateButton();
        }
        @Override public void onPause(LifecycleOwner owner) {
            Flow f = flow;
            boolean cancel = lifecycle.pause(f == null ? null : f.phase);
            if (cancel && f != null) {
                // External picker/consent is the only allowed deferred result.
                // Cancel capture/authorization/identity rather than launching from background.
                if (alive()) finish(f, R.string.drive_authorization_cancelled);
                else close();
            }
            updateButton();
        }
        @Override public void onDestroy(LifecycleOwner owner) { close(); }
    };

    DriveReconnectOnlyUi(AppCompatActivity activity, String video, LinearLayout panel, Executor io,
            BooleanSupplier allowed, Runnable started, IntConsumer finished, Runnable changed) {
        this(activity, video, panel, io, allowed, started, finished, changed,
                activity.getActivityResultRegistry(), new PlatformAuthorization(activity));
    }

    DriveReconnectOnlyUi(AppCompatActivity activity, String video, LinearLayout panel, Executor io,
            BooleanSupplier allowed, Runnable started, IntConsumer finished, Runnable changed,
            ActivityResultRegistry registry, AuthorizationPort authorizationPort) {
        this.activity = activity; this.context = activity.getApplicationContext();
        if (registry != activity.getActivityResultRegistry() || !(authorizationPort instanceof PlatformAuthorization)) {
            if (!BuildConfig.DEBUG || !"com.alroy.beatdrop.managedqr".equals(activity.getPackageName()))
                throw new IllegalArgumentException("Synthetic reconnect boundary is restricted to disposable proof builds");
        }
        this.registry = java.util.Objects.requireNonNull(registry);
        this.authorizationPort = java.util.Objects.requireNonNull(authorizationPort);
        this.video = video; this.io = io; this.allowed = allowed;
        this.started = started; this.finished = finished; this.changed = changed;
        detail = new TextView(activity);
        detail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(detail);
        button = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(R.string.drive_reconnect_only_button);
        button.setAllCaps(false);
        button.setOnClickListener(view -> begin());
        panel.addView(button);
        display();
        activity.getLifecycle().addObserver(lifecycleObserver);
    }

    boolean active() { return flow != null; }
    boolean blocksManual() {
        return active() || status == null || status == DriveSyncQueue.ReconnectStatus.UNAVAILABLE
                || status == DriveSyncQueue.ReconnectStatus.NEEDS_RECONNECT
                || status == DriveSyncQueue.ReconnectStatus.HELD_REVIEW;
    }
    void updateButton() {
        button.setVisibility(status == DriveSyncQueue.ReconnectStatus.NEEDS_RECONNECT
                ? View.VISIBLE : View.GONE);
        button.setEnabled(lifecycle.foreground() && !active() && allowed.getAsBoolean());
    }
    private boolean alive() { return !closed && !activity.isFinishing() && !activity.isDestroyed(); }
    private boolean current(Flow f, Phase phase) { return alive() && flow == f && f.phase == phase; }
    private boolean foreground(Flow f, Phase phase) {
        if (!current(f, phase)) return false;
        if (lifecycle.foreground()) return true;
        finish(f, R.string.drive_authorization_cancelled);
        return false;
    }

    /** Results from an already launched external screen may arrive at STARTED.
     * Defer exactly once, without extracting an authorization token while stopped. */
    private void defer(Flow f, Phase ready, Runnable continuation) {
        if (!alive() || flow != f || !DriveReconnectUiLifecycle.mayDefer(ready) || f.deferred != null) return;
        f.phase = ready;
        f.deferred = new DriveReconnectUiLifecycle.Deferred(continuation);
        resumeDeferred(f);
    }

    private void resumeDeferred(Flow f) {
        if (!alive() || flow != f || f.deferred == null) return;
        Runnable next = f.deferred.take(lifecycle.foreground());
        if (next == null) return;
        f.deferred = null;
        next.run();
    }

    void refreshIfUnrequested() { if (readGeneration == 0) refresh(); }

    /** A visible screen start/terminal action only; no timer, network or provider call. */
    void refresh() {
        if (!alive() || active()) return;
        long generation = ++readGeneration;
        status = null;
        display(); changed.run();
        try {
            io.execute(() -> {
                var read = readStatus();
                activity.runOnUiThread(() -> {
                    if (!alive() || active() || generation != readGeneration) return;
                    status = read;
                    display(); changed.run();
                });
            });
        } catch (RuntimeException unavailable) {
            status = DriveSyncQueue.ReconnectStatus.UNAVAILABLE;
            display(); changed.run();
        }
    }

    private DriveSyncQueue.ReconnectStatus readStatus() {
        try { return DriveSyncNativeRunner.queue(context).localReconnectStatus(video); }
        catch (IOException | RuntimeException unavailable) { return DriveSyncQueue.ReconnectStatus.UNAVAILABLE; }
    }

    private void display() {
        int text = status == null ? R.string.drive_reconnect_only_checking : switch (status) {
            case NONE -> 0;
            case NEEDS_RECONNECT -> R.string.drive_reconnect_only_needed;
            case CONNECTED_PAUSED -> R.string.drive_reconnect_only_connected;
            case CONNECTED_COMPLETED -> R.string.drive_reconnect_only_completed;
            case HELD_REVIEW -> R.string.drive_reconnect_only_held;
            case ACTIVE -> 0;
            case UNAVAILABLE -> R.string.drive_reconnect_only_unavailable;
        };
        detail.setVisibility(text == 0 ? View.GONE : View.VISIBLE);
        if (text != 0) detail.setText(text);
        updateButton();
    }

    private void begin() {
        if (!alive() || !lifecycle.foreground() || active() || !allowed.getAsBoolean()
                || status != DriveSyncQueue.ReconnectStatus.NEEDS_RECONNECT) return;
        final Flow f;
        try { f = new Flow(DriveSyncQueue.confirmReconnect(video)); }
        catch (IOException invalid) { return; }
        flow = f; ++readGeneration;
        started.run(); updateButton();
        try {
            io.execute(() -> {
                DriveSyncQueue queue = null;
                DriveSyncQueue.ReconnectAttempt attempt = null;
                try {
                    queue = DriveSyncNativeRunner.queue(context);
                    attempt = queue.captureReconnect(f.offer);
                } catch (IOException | RuntimeException unavailable) { /* Fail closed. */ }
                var capturedQueue = queue; var capturedAttempt = attempt;
                activity.runOnUiThread(() -> {
                    if (!foreground(f, Phase.CAPTURE)) { f.offer.cancel(); return; }
                    if (capturedAttempt == null) { finish(f, R.string.drive_reconnect_only_unavailable); return; }
                    f.queue = capturedQueue; f.attempt = capturedAttempt;
                    pick(f);
                });
            });
        } catch (RuntimeException unavailable) { finish(f, R.string.drive_reconnect_only_unavailable); }
    }

    private void pick(Flow f) {
        if (!foreground(f, Phase.CAPTURE)) return;
        f.phase = Phase.PICKER;
        try {
            // Unique per-attempt keys, with no saved-state restoration or reuse on rotation.
            f.picker = registry.register("drive-reconnect-account-" + f.key,
                    new ActivityResultContracts.StartActivityForResult(), result -> {
                if (!current(f, Phase.PICKER)) return;
                f.picker.unregister(); f.picker = null;
                Intent data = result.getData();
                String email = data == null ? null : data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
                String type = data == null ? null : data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE);
                if (result.getResultCode() != Activity.RESULT_OK || email == null || email.isBlank()
                        || !"com.google".equals(type)) {
                    finish(f, R.string.drive_authorization_cancelled); return;
                }
                Account selected = new Account(email, type);
                defer(f, Phase.ACCOUNT_READY, () -> {
                    if (!foreground(f, Phase.ACCOUNT_READY)) return;
                    f.selected = selected;
                    authorize(f);
                });
            });
            f.picker.launch(AccountPicker.newChooseAccountIntent(
                    new AccountPicker.AccountChooserOptions.Builder().setAllowableAccountsTypes(List.of("com.google"))
                            .setAlwaysShowAccountPicker(true).build()));
        } catch (RuntimeException unavailable) { finish(f, R.string.drive_authorization_unavailable); }
    }

    private void authorize(Flow f) {
        if (!foreground(f, Phase.ACCOUNT_READY)) return;
        f.phase = Phase.AUTHORIZE;
        try {
            authorizationPort.authorize(f.selected, result -> {
                        if (!foreground(f, Phase.AUTHORIZE)) return;
                        if (result == null) { finish(f, R.string.drive_authorization_unavailable); return; }
                        if (result.hasResolution()) resolve(f, result);
                        else authorized(f, Phase.AUTHORIZE, result);
                    }, () -> {
                        if (current(f, Phase.AUTHORIZE)) finish(f, R.string.drive_authorization_unavailable);
                    }, () -> {
                        if (current(f, Phase.AUTHORIZE)) finish(f, R.string.drive_authorization_cancelled);
                    });
        } catch (RuntimeException unavailable) { finish(f, R.string.drive_authorization_unavailable); }
    }

    private void resolve(Flow f, Grant result) {
        if (!foreground(f, Phase.AUTHORIZE)) return;
        var pending = result.resolution();
        if (pending == null) { finish(f, R.string.drive_authorization_unavailable); return; }
        f.phase = Phase.RESOLUTION;
        try {
            f.resolution = registry.register("drive-reconnect-consent-" + f.key,
                    new ActivityResultContracts.StartIntentSenderForResult(), response -> {
                if (!current(f, Phase.RESOLUTION)) return;
                f.resolution.unregister(); f.resolution = null;
                if (response.getResultCode() != Activity.RESULT_OK || response.getData() == null) {
                    finish(f, R.string.drive_authorization_cancelled); return;
                }
                Intent responseData = response.getData();
                // Keep only the original external result in memory; extract credentials
                // after RESUMED. Disposal clears the deferred closure.
                defer(f, Phase.CONSENT_READY, () -> {
                    if (!foreground(f, Phase.CONSENT_READY)) return;
                    try {
                        authorized(f, Phase.CONSENT_READY, authorizationPort.decode(responseData));
                    } catch (ApiException | RuntimeException failure) {
                        finish(f, R.string.drive_authorization_unavailable);
                    }
                });
            });
            f.resolution.launch(new IntentSenderRequest.Builder(pending).build());
        } catch (RuntimeException unavailable) { finish(f, R.string.drive_authorization_unavailable); }
    }

    private void authorized(Flow f, Phase expected, Grant result) {
        if (!foreground(f, expected)) return;
        if (result == null) { finish(f, R.string.drive_authorization_unavailable); return; }
        String token = result.token();
        if (result.hasResolution() || result.scopes() == null
                || !new HashSet<>(result.scopes()).equals(Set.of(DriveVideoUpload.SCOPE))
                || token == null || token.isBlank() || f.selected == null) {
            finish(f, R.string.drive_authorization_cancelled); return;
        }
        f.phase = Phase.COMPLETE;
        f.wireAllowed = true;
        String email = f.selected.name;
        f.selected = null;
        // One ephemeral token only to original captured connection, never to LinkState or transfer.
        try {
            io.execute(() -> {
                try {
                    if (!f.wireAllowed || !lifecycle.foreground())
                        throw new IOException("Reconnect foreground ended");
                    DriveVideoUpload.Transport provider = authorizationPort.transport(token);
                    f.queue.completeReconnect(f.attempt, email, (method, uri, headers, body) -> {
                        // Recheck immediately at the sole identity wire admission.
                        if (!f.wireAllowed || !lifecycle.foreground() || !"GET".equals(method)
                                || !"/drive/v3/about".equals(uri.getPath()))
                            throw new IOException("Reconnect foreground ended");
                        return provider.exchange(method, uri, headers, body);
                    });
                } catch (IOException | RuntimeException unavailable) { /* Read actual local result below. */ }
                var read = readStatus();
                activity.runOnUiThread(() -> {
                    if (!current(f, Phase.COMPLETE)) return;
                    int message = switch (read) {
                        case CONNECTED_PAUSED -> R.string.drive_reconnect_only_connected;
                        case CONNECTED_COMPLETED -> R.string.drive_reconnect_only_completed;
                        case HELD_REVIEW -> R.string.drive_reconnect_only_held;
                        default -> R.string.drive_reconnect_only_unavailable;
                    };
                    // Result is based on durable readback, not the callback's success alone.
                    finish(f, message);
                });
            });
        } catch (RuntimeException unavailable) { finish(f, R.string.drive_reconnect_only_unavailable); }
    }

    private void finish(Flow f, int message) {
        if (!alive() || flow != f) return;
        f.cancel(); flow = null; status = null; ++readGeneration;
        display();
        finished.accept(message); // existing Activity idle path requests fresh local readback
    }

    @Override public void close() {
        if (closed) return;
        closed = true; ++readGeneration;
        lifecycle.close();
        activity.getLifecycle().removeObserver(lifecycleObserver);
        if (flow != null) { flow.cancel(); flow = null; }
        status = null;
    }
}
