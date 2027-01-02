package com.alroy.beatdrop;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Disposable emulator only. No Google account, request or real media. */
final class DriveProof {
    private static final String ACTIVITY = "com.alroy.beatdrop.DriveDeliveryActivity";
    private final Instrumentation device;

    DriveProof(Instrumentation device) { this.device = device; }

    void run(String fixture) throws Exception {
        Uri video = null;
        try {
            Context context = device.getTargetContext();
            ContentValues row = new ContentValues();
            row.put(MediaStore.Video.Media.DISPLAY_NAME, "BeatDrop-DriveProof-Synthetic.mp4");
            row.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            row.put(MediaStore.Video.Media.IS_PENDING, 1);
            video = context.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, row);
            require(video != null, "Synthetic MediaStore insert failed");
            try (OutputStream out = context.getContentResolver().openOutputStream(video)) {
                out.write(Base64.decode(fixture, Base64.DEFAULT));
            }
            ContentValues published = new ContentValues();
            published.put(MediaStore.Video.Media.IS_PENDING, 0);
            context.getContentResolver().update(video, published, null, null);
            Intent intent = MainActivity.directDriveIntent(context, BuildConfig.DRIVE_DELIVERY,
                    false, true, true, video.toString(), "Synthetic Drive proof");
            require(intent != null && intent.getComponent() != null
                    && ACTIVITY.equals(intent.getComponent().getClassName())
                    && context.getPackageName().equals(intent.getComponent().getPackageName()),
                    "Direct upload did not select Drive activity");
            require(intent.getExtras() != null && intent.getExtras().keySet().equals(java.util.Set.of("video", "label"))
                    && video.toString().equals(intent.getStringExtra("video"))
                    && "Synthetic Drive proof".equals(intent.getStringExtra("label"))
                    && intent.getAction() == null && intent.getData() == null && intent.getClipData() == null
                    && intent.getFlags() == 0, "Direct upload included unintended queue, recipient, or share data");
            require(MainActivity.directDriveIntent(context, false, false, true, true, video.toString(), "Synthetic") == null,
                    "Disabled build could launch Drive");
            require(MainActivity.directDriveIntent(context, true, true, true, true, video.toString(), "Synthetic") == null,
                    "Busy library could launch Drive");
            require(MainActivity.directDriveIntent(context, true, false, false, true, video.toString(), "Synthetic") == null,
                    "Missing video access could launch Drive");
            require(MainActivity.directDriveIntent(context, true, false, true, false, video.toString(), "Synthetic") == null,
                    "Stale clip could launch Drive");
            require(MainActivity.directDriveIntent(context, true, false, true, true, "https://example.invalid/video", "Synthetic") == null,
                    "Non-local clip could launch Drive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            verifyDirectHomeButton(context, video.toString());
            verifyProductionRecovery(context, true);
            verifyProductionRecovery(context, false);
            verifyAuthorizationAfterRecreation(intent, false);
            verifyAuthorizationAfterRecreation(intent, true);
            verifyPrivateReceiptAfterRecreation(intent);
            verifyUnresolvedReceiptPresentation(intent);
            verifyReviewSharesOnlyTheConfirmedLink(intent);
        } finally {
            if (video != null) {
                new java.io.File(device.getTargetContext().getNoBackupFilesDir(),
                        "drive-upload-" + DriveUploadJournal.hash(video.toString())).delete();
                device.getTargetContext().getContentResolver().delete(video, null, null);
            }
        }
    }

    /** Opens the actual selected Home clip button; no account picker or provider access. */
    private void captureDriveDialogProof(Context context) throws Exception {
        // Exact-dialog proof: screenshot while the real Drive dialog is open over Home,
        // and fail if the area around it is the opaque black window from Preview 852.
        device.getUiAutomation().waitForIdle(500, 5000);
        Bitmap shot = device.getUiAutomation().takeScreenshot();
        require(shot != null, "Drive dialog screenshot failed");
        int bright = 0;
        int sampled = 0;
        for (int y = shot.getHeight() / 10; y < shot.getHeight(); y += shot.getHeight() / 20) {
            for (int x : new int[] {2, shot.getWidth() - 3}) {
                int pixel = shot.getPixel(x, y);
                sampled++;
                if (Math.max(Color.red(pixel), Math.max(Color.green(pixel), Color.blue(pixel))) > 40) bright++;
            }
        }
        require(bright > sampled / 4, "Drive dialog background is black: bright=" + bright + "/" + sampled);
        File out = new File(context.getExternalFilesDir(null), "drive-dialog.png");
        try (FileOutputStream stream = new FileOutputStream(out)) {
            require(shot.compress(Bitmap.CompressFormat.PNG, 100, stream), "Drive dialog PNG failed");
        }
    }

    private void verifyDirectHomeButton(Context context, String video) throws Exception {
        require("com.alroy.beatdrop.managedqr".equals(context.getPackageName()),
                "Direct Home proof is for the disposable managed-QR app only");
        if (android.os.Build.VERSION.SDK_INT < 33) throw new AssertionError("Direct Home proof requires API 33+");
        String permission = android.Manifest.permission.READ_MEDIA_VIDEO;
        if (context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            device.getUiAutomation().grantRuntimePermission(context.getPackageName(), permission);
        require(context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                "Disposable fixture media permission unavailable");
        LocalMedia.Clip selected = LocalMedia.read(context.getContentResolver()).stream()
                .filter(clip -> video.equals(clip.id())).findFirst().orElseThrow();
        String name = selected.name() == null || selected.name().trim().isEmpty()
                ? context.getString(R.string.unnamed_video) : selected.name();
        for (String language : new String[]{"en", "he", "es"}) {
            android.content.res.Configuration config = new android.content.res.Configuration(context.getResources().getConfiguration());
            config.setLocale(java.util.Locale.forLanguageTag(language));
            String expected = switch (language) {
                case "he" -> "העלאה ל־Drive";
                case "es" -> "Subir a Drive";
                default -> "Upload to Drive";
            };
            require(expected.equals(context.createConfigurationContext(config).getString(R.string.video_upload_drive)),
                    "Missing direct upload translation: " + language);
        }
        java.util.List<DeliveryRequest.Item> before = java.util.List.copyOf(new DeliveryStore(context).read());
        Activity home = device.startActivitySync(new Intent().setClassName(context.getPackageName(),
                MainActivity.class.getName()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor(ACTIVITY, null, false);
        device.addMonitor(monitor);
        Activity drive = null;
        try {
            AtomicReference<Button> selectedButton = new AtomicReference<>();
            String description = home.getString(R.string.video_upload_drive) + ": " + name;
            long deadline = android.os.SystemClock.uptimeMillis() + 10000;
            while (selectedButton.get() == null && android.os.SystemClock.uptimeMillis() < deadline) {
                onMain(() -> selectedButton.set(findDirectButton(home.getWindow().getDecorView(), description)));
                if (selectedButton.get() == null) Thread.sleep(100);
            }
            Button button = selectedButton.get();
            require(button != null, "Actual Home selected video lacked direct upload button");
            onMain(() -> button.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, button.getWidth(), button.getHeight()), true));
            device.waitForIdleSync();
            onMain(() -> {
                android.graphics.Rect visible = new android.graphics.Rect();
                int minHeight = MaterialUi.dp(home, 48);
                require(button.isShown() && button.isEnabled() && button.getHeight() >= minHeight
                        && button.getGlobalVisibleRect(visible) && visible.height() >= minHeight
                        && home.getString(R.string.video_upload_drive).contentEquals(button.getText()),
                        "Direct Drive button was not visibly accessible");
                require(button.performClick(), "Actual Home direct upload click failed");
            });
            drive = device.waitForMonitorWithTimeout(monitor, 10000);
            require(drive != null, "Direct Home action did not open Drive screen");
            Activity opened = drive;
            device.waitForIdleSync();
            awaitLocalRecoveryNone(opened);
        captureDriveDialogProof(context);
            onMain(() -> {
                Intent actual = opened.getIntent();
                require(actual.getExtras() != null && actual.getExtras().keySet().equals(java.util.Set.of("video", "label"))
                        && video.equals(actual.getStringExtra("video")) && name.equals(actual.getStringExtra("label")),
                        "Actual Home launch did not preserve video-only intent");
                require(button(opened, "upload").isShown() && button(opened, "upload").isEnabled()
                        && !button(opened, "share").isEnabled(),
                        "Direct activity did not require explicit private upload first");
            });
            require(before.equals(new DeliveryStore(context).read()), "Direct upload opened or changed recipient queue");
        } finally {
            device.removeMonitor(monitor);
            if (drive != null) {
                Activity opened = drive;
                onMain(opened::finish);
            }
            onMain(home::finish);
            device.waitForIdleSync();
        }
    }

    private static Button findDirectButton(android.view.View view, String description) {
        if (view instanceof Button button && button.getId() == R.id.direct_drive_button
                && description.contentEquals(button.getContentDescription() == null ? "" : button.getContentDescription())) return button;
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) {
                Button found = findDirectButton(group.getChildAt(i), description);
                if (found != null) return found;
            }
        return null;
    }

    /** Actual production methods, injected transport, a fresh ViewModel and disposable MediaStore fixture. */
    private void verifyProductionRecovery(Context context, boolean permissionApplied) throws Exception {
        byte[] selected = new byte[DriveVideoUpload.CHUNK_BYTES + 257];
        for (int i = 0; i < selected.length; i++) selected[i] = (byte)(i * 19 + 11);
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, "DriveRecoverySynthetic-" + permissionApplied + ".mp4");
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri uri = context.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        require(uri != null, "Recovery fixture unavailable");
        String video = uri.toString();
        String key = DriveUploadJournal.hash(video);
        DriveDeliveryActivity.LinkState first = new DriveDeliveryActivity.LinkState();
        DriveDeliveryActivity.LinkState resumed = new DriveDeliveryActivity.LinkState();
        final boolean[] sourceDeleted = {false};
        try (AutoCloseable cleanup = () -> {
            first.onCleared();
            resumed.onCleared();
            // Only disposable synthetic records created by this proof are removed.
            for (String name : new String[]{"drive-upload-" + key, "drive-video-" + key, "drive-video-" + key + ".tmp"})
                new java.io.File(context.getNoBackupFilesDir(), name).delete();
            if (!sourceDeleted[0]) context.getContentResolver().delete(uri, null, null);
        }) {
            try (OutputStream out = context.getContentResolver().openOutputStream(uri)) { out.write(selected); }
            ContentValues published = new ContentValues();
            published.put(MediaStore.Video.Media.IS_PENDING, 0);
            context.getContentResolver().update(uri, published, null, null);
            FakeRecoveryDrive provider = new FakeRecoveryDrive(selected, permissionApplied);
            Method upload = DriveDeliveryActivity.class.getDeclaredMethod("uploadOne", Context.class,
                    String.class, String.class, DriveVideoUpload.Transport.class, DriveDeliveryActivity.LinkState.class, String.class);
            upload.setAccessible(true);
            Method share = DriveDeliveryActivity.class.getDeclaredMethod("verifiedShare", Context.class,
                    String.class, String.class, String.class, DriveVideoUpload.Transport.class);
            share.setAccessible(true);
            expectIoFailure(() -> upload.invoke(null, context, video, "Recovery synthetic", provider, first, provider.email()));
            require(provider.accepted.size() == DriveVideoUpload.CHUNK_BYTES && provider.creates == 1,
                    "Interrupted first chunk not durably accepted");
            DriveUploadJournal journal = new DriveUploadJournal(context, video);
            DriveUploadJournal.Entry interrupted = journal.read();
            require(interrupted != null && !interrupted.complete() && interrupted.session() != null,
                    "Production upload failed to persist resume state");
            if (!permissionApplied) verifyDiscardAndRestage(context, uri, video, key, selected, provider, first, upload, journal, interrupted);
            // A later Activity uses the staged bytes, even if the source no longer exists.
            sourceDeleted[0] = context.getContentResolver().delete(uri, null, null) == 1;
            require(sourceDeleted[0], "Synthetic original video deletion was not confirmed");
            provider.other = true;
            expectIoFailure(() -> upload.invoke(null, context, video, "Recovery synthetic", provider, resumed, provider.email()));
            require(provider.creates == 1 && provider.accepted.size() == DriveVideoUpload.CHUNK_BYTES,
                    "Different account was allowed to mutate upload");
            provider.other = false;
            String recovered = (String) upload.invoke(null, context, video, "Recovery synthetic", provider, resumed, provider.email());
            require("RecoveryFixtureId".equals(recovered) && provider.creates == 1 && provider.reservations == 1,
                    "Resume allocated a second file");
            require(java.util.Arrays.equals(selected, provider.accepted.toByteArray()), "Resumed bytes differ from immutable fixture");
            require(journal.read().complete(), "Production receipt not committed");
            require(!new java.io.File(context.getNoBackupFilesDir(), "drive-video-" + key).exists(),
                    "Completed local staging was not cleaned");
            Method check = DriveDeliveryActivity.class.getDeclaredMethod("verifiedShare", Context.class,
                    String.class, String.class, String.class, DriveVideoUpload.Transport.class, boolean.class,
                    java.util.function.Consumer.class, java.util.function.Consumer.class);
            check.setAccessible(true);
            java.util.function.Consumer<String> noChange = ignored -> {};
            expectIoFailure(() -> check.invoke(null, context, video, recovered, provider.email(), provider, false, noChange, noChange));
            require(provider.permissionWrites == 0 && "NONE".equals(journal.read().permission()),
                    "Read-only link check granted permission on a private file");
            expectIoFailure(() -> share.invoke(null, context, video, recovered, provider.email(), provider));
            require(provider.permissionWrites == 1 && "INTENT".equals(journal.read().permission()),
                    "Ambiguous permission POST not durably recorded");
            DriveDeliveryActivity.LinkState reopened = new DriveDeliveryActivity.LinkState();
            try {
                String persisted = (String) upload.invoke(null, context, video, "Recovery synthetic", provider, reopened, provider.email());
                require(recovered.equals(persisted) && recovered.equals(reopened.unresolvedPermissionFileId)
                        && reopened.confirmedPermissionFileId == null, "Restart did not show durable permission uncertainty");
            } finally { reopened.onCleared(); }
            if (permissionApplied) {
                String link = (String) check.invoke(null, context, video, recovered, provider.email(), provider, false, noChange, noChange);
                require("https://drive.google.com/file/d/RecoveryFixtureId/view".equals(link)
                        && "CONFIRMED".equals(journal.read().permission()), "Verified exact permission was not reconciled");
            } else {
                expectIoFailure(() -> check.invoke(null, context, video, recovered, provider.email(), provider, false, noChange, noChange));
                require("INTENT".equals(journal.read().permission()), "Absent permission incorrectly became confirmed");
            }
            require(provider.permissionWrites == 1, "Ambiguous permission POST repeated");
        }
    }

    private void verifyDiscardAndRestage(Context context, Uri uri, String video, String key, byte[] selected,
            FakeRecoveryDrive provider, DriveDeliveryActivity.LinkState state, Method upload,
            DriveUploadJournal journal, DriveUploadJournal.Entry interrupted) throws Exception {
        java.io.File staged = new java.io.File(context.getNoBackupFilesDir(), "drive-video-" + key);
        java.io.File temp = new java.io.File(staged.getPath() + ".tmp");
        require(staged.isFile(), "Initial staged copy missing");
        try (java.io.FileOutputStream transientCopy = new java.io.FileOutputStream(temp)) { transientCopy.write(1); }
        Method discard = DriveDeliveryActivity.class.getDeclaredMethod("removeLocalStage", Context.class, String.class);
        discard.setAccessible(true);
        int priorPuts = provider.putCalls;
        require(Boolean.TRUE.equals(discard.invoke(null, context, video)), "Explicit stage discard failed");
        require(!staged.exists() && !temp.exists() && interrupted.equals(journal.read()), "Discard removed remote reservation or retained local copy");
        try (java.io.InputStream source = context.getContentResolver().openInputStream(uri)) {
            require(source != null && java.util.Arrays.equals(selected, source.readAllBytes()), "Discard modified original media");
        }
        byte[] changed = selected.clone();
        changed[0] ^= 1;
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) { out.write(changed); }
        expectIoFailure(() -> upload.invoke(null, context, video, "Recovery synthetic", provider, state, provider.email()));
        require(!staged.exists() && interrupted.equals(journal.read()) && provider.putCalls == priorPuts
                && provider.creates == 1 && provider.reservations == 1, "Changed restage reached remote mutation or lost reservation");
        try (OutputStream out = context.getContentResolver().openOutputStream(uri, "wt")) { out.write(selected); }
        provider.failNextPut = true;
        expectIoFailure(() -> upload.invoke(null, context, video, "Recovery synthetic", provider, state, provider.email()));
        require(staged.isFile() && interrupted.equals(journal.read()) && provider.accepted.size() == DriveVideoUpload.CHUNK_BYTES
                && !provider.failNextPut && provider.creates == 1, "Matching restage did not preserve same resumable transfer");
    }

    private void verifyUnresolvedReceiptPresentation(Intent intent) throws Exception {
        Activity activity = device.startActivitySync(intent);
        device.waitForIdleSync();
        try {
            onMain(() -> {
                Field field = activity.getClass().getDeclaredField("linkState");
                field.setAccessible(true);
                DriveDeliveryActivity.LinkState state = (DriveDeliveryActivity.LinkState) field.get(activity);
                state.unresolvedPermissionFileId = "SyntheticUnresolved";
                Method receipt = activity.getClass().getDeclaredMethod("onPrivateUploadReady", String.class, String.class);
                receipt.setAccessible(true);
                receipt.invoke(activity, "SyntheticUnresolved", "synthetic-not-a-credential");
                Field status = activity.getClass().getDeclaredField("status");
                status.setAccessible(true);
                require(label("drive_permission_unresolved").contentEquals(((android.widget.TextView) status.get(activity)).getText()),
                        "Unresolved receipt claimed private upload");
                require(label("drive_check_link").contentEquals(button(activity, "share").getText()),
                        "Unresolved receipt did not offer read-only link check");
            });
            awaitLocalRecoveryNone(activity);
            onMain(() -> {
                require(!button(activity, "upload").isEnabled() && button(activity, "share").isEnabled(),
                        "Unresolved receipt did not restore only the permitted link check");
                require(label("drive_check_link").contentEquals(button(activity, "share").getText()),
                        "Settled recovery changed the unresolved receipt action");
            });
        } finally { onMain(activity::finish); }
        device.waitForIdleSync();
    }

    private static void expectIoFailure(ThrowingCall call) throws Exception {
        try { call.run(); }
        catch (java.lang.reflect.InvocationTargetException error) {
            if (error.getCause() instanceof java.io.IOException) return;
            throw error;
        }
        throw new AssertionError("Expected production fail-closed IOException");
    }

    @FunctionalInterface private interface ThrowingCall { void run() throws Exception; }

    private static final class FakeRecoveryDrive implements DriveVideoUpload.Transport {
        final byte[] expected;
        final String digest;
        final boolean permissionApplied;
        final java.io.ByteArrayOutputStream accepted = new java.io.ByteArrayOutputStream();
        int creates, reservations, permissionWrites, putCalls;
        boolean other, allowed, failNextPut;
        FakeRecoveryDrive(byte[] expected, boolean permissionApplied) throws Exception {
            this.expected = expected;
            this.permissionApplied = permissionApplied;
            digest = DriveUploadJournal.hex(java.security.MessageDigest.getInstance("SHA-256").digest(expected));
        }
        String email() { return other ? "other@example.invalid" : "owner@example.invalid"; }
        public DriveVideoUpload.Response exchange(String method, java.net.URI uri,
                java.util.Map<String, String> headers, byte[] body) throws java.io.IOException {
            require("www.googleapis.com".equals(uri.getHost()), "Unexpected provider endpoint");
            String path = uri.getPath();
            if ("GET".equals(method) && "/drive/v3/about".equals(path))
                return new DriveVideoUpload.Response(200, null, null, null, null, null,
                        other ? "OtherOwner" : "SyntheticOwner", null, null, false, email(), null, false, null);
            require(!other, "Cross-account provider operation beyond identity read");
            if ("GET".equals(method) && path.endsWith("/generateIds")) {
                reservations++;
                return new DriveVideoUpload.Response(200, null, null, null, null, "RecoveryFixtureId", null,
                        null, null, false, null, null, false, null);
            }
            if ("POST".equals(method) && "/upload/drive/v3/files".equals(path)) {
                creates++;
                require(new String(body, java.nio.charset.StandardCharsets.UTF_8).contains("RecoveryFixtureId"),
                        "Create omitted reserved ID");
                return new DriveVideoUpload.Response(200, "https://www.googleapis.com/upload/drive/v3/files?upload_id=Synthetic", null, null);
            }
            if ("PUT".equals(method) && "/upload/drive/v3/files".equals(path)) {
                putCalls++;
                if (body.length == 0) return new DriveVideoUpload.Response(308, null,
                        accepted.size() == 0 ? null : "bytes=0-" + (accepted.size() - 1), null);
                int offset = accepted.size();
                require(java.util.Arrays.equals(body, java.util.Arrays.copyOfRange(expected, offset, offset + body.length)),
                        "Production PUT changed or repeated bytes");
                if (failNextPut) { failNextPut = false; throw new java.io.IOException("Synthetic network cut before restored chunk"); }
                accepted.write(body, 0, body.length);
                if (offset == 0) throw new java.io.IOException("Synthetic network cut after first chunk");
                return new DriveVideoUpload.Response(200, null, null, "RecoveryFixtureId");
            }
            if (path.equals("/drive/v3/files/RecoveryFixtureId/permissions")) {
                if ("POST".equals(method)) {
                    permissionWrites++;
                    String policy = new String(body, java.nio.charset.StandardCharsets.UTF_8);
                    require(policy.contains("\"type\":\"anyone\"") && policy.contains("\"role\":\"reader\"")
                            && policy.contains("\"allowFileDiscovery\":false"), "Unexpected permission policy");
                    allowed = permissionApplied;
                    throw new java.io.IOException("Synthetic lost permission response");
                }
                require("GET".equals(method), "Unexpected permission method");
                return new DriveVideoUpload.Response(200, null, null, null, null, null, null,
                        null, null, false, null, null, false, allowed ? "EXACT" : "ABSENT");
            }
            if ("GET".equals(method) && path.equals("/drive/v3/files/RecoveryFixtureId")) {
                require(accepted.size() == expected.length, "Receipt requested before upload completion");
                return new DriveVideoUpload.Response(200, null, null, "RecoveryFixtureId",
                        allowed ? "https://drive.google.com/file/d/RecoveryFixtureId/view" : null, null, null,
                        Long.toString(expected.length), digest, true, null, "video/mp4", true, null);
            }
            throw new AssertionError("Unexpected synthetic Drive operation");
        }
    }

    private void verifyAuthorizationAfterRecreation(Intent intent, boolean lostLinkReceipt) throws Exception {
        Activity original = device.startActivitySync(intent);
        device.waitForIdleSync();
        Application app = original.getApplication();
        AtomicReference<Activity> next = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        Application.ActivityLifecycleCallbacks observer = new RecreationObserver(original, next, resumed);
        try {
            onMain(() -> {
                Field awaiting = original.getClass().getDeclaredField("awaitingConsent");
                awaiting.setAccessible(true);
                awaiting.setBoolean(original, true);
                Field purpose = original.getClass().getDeclaredField("authorizationForLink");
                purpose.setAccessible(true);
                purpose.setBoolean(original, lostLinkReceipt);
                app.registerActivityLifecycleCallbacks(observer);
                original.recreate();
            });
            require(resumed.await(12, TimeUnit.SECONDS), "Pending consent screen did not recreate");
            Activity replacement = next.get();
            onMain(() -> {
                require(!button(replacement, "upload").isEnabled(), "Duplicate authorization offered during result wait");
                Method callback = replacement.getClass().getDeclaredMethod("onAuthorizationResult", int.class, Intent.class);
                callback.setAccessible(true);
                callback.invoke(replacement, lostLinkReceipt ? Activity.RESULT_OK : Activity.RESULT_CANCELED,
                        lostLinkReceipt ? new Intent() : null);
                // The result clears the old action immediately; a new manual action
                // remains blocked while the selected URI's fresh local proof runs.
                require(localRecoveryStatus(replacement) == null, "Fresh local recovery proof was skipped");
                require(!button(replacement, "upload").isEnabled()
                        && !button(replacement, "share").isEnabled(), "Manual actions escaped local recovery verification");
            });
            awaitLocalRecoveryNone(replacement);
            onMain(() -> {
                require(button(replacement, "upload").isEnabled(), "Explicit upload was not restored");
                if (lostLinkReceipt) {
                    Field status = replacement.getClass().getDeclaredField("status");
                    status.setAccessible(true);
                    require(label("drive_reconnect_session_lost").contentEquals(
                            ((android.widget.TextView) status.get(replacement)).getText()),
                            "Lost link reconnect was treated as an initial upload result");
                }
                require(!button(replacement, "share").isEnabled(), "Cancelled application could share");
                replacement.finish();
            });
        } finally {
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
        device.waitForIdleSync();
    }

    private void verifyPrivateReceiptAfterRecreation(Intent intent) throws Exception {
        Activity first = device.startActivitySync(intent);
        device.waitForIdleSync();
        AtomicReference<Activity> next = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        Application app = first.getApplication();
        Application.ActivityLifecycleCallbacks observer = new RecreationObserver(first, next, resumed);
        try {
            onMain(() -> {
                require(!button(first, "share").isEnabled(), "Link creation available before private upload");
                Method receipt = first.getClass().getDeclaredMethod("onPrivateUploadReady", String.class, String.class);
                receipt.setAccessible(true);
                receipt.invoke(first, "SyntheticFile", "synthetic-not-a-credential");
                app.registerActivityLifecycleCallbacks(observer);
                first.recreate();
            });
            require(resumed.await(12, TimeUnit.SECONDS), "Private receipt screen did not recreate");
            Activity replacement = next.get();
            awaitLocalRecoveryNone(replacement);
            onMain(() -> {
                require(!button(replacement, "upload").isEnabled(), "Recreated screen offered duplicate upload");
                require(button(replacement, "share").isEnabled(), "Private receipt was lost");
                require(label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                        "Private upload was incorrectly shown as shared");
                require(button(replacement, "share").performClick(), "Could not open link consent");
            });
            assertAndCancelConsent(replacement, intent);
            device.waitForIdleSync();
            awaitLocalRecoveryNone(replacement);
            onMain(() -> {
                require(!button(replacement, "upload").isEnabled(), "Cancellation enabled duplicate upload");
                require(button(replacement, "share").isEnabled(), "Cancellation discarded private receipt");
                require(label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                        "Cancellation made the link appear shared");
                Field field = replacement.getClass().getDeclaredField("linkState");
                field.setAccessible(true);
                DriveDeliveryActivity.LinkState state = (DriveDeliveryActivity.LinkState) field.get(replacement);
                state.createLink(intent.getStringExtra("video"),
                        () -> { throw new DriveVideoUpload.AuthorizationExpired(); });
            });
            require(awaitText(label("drive_link_reconnect"), false), "Expired access did not offer reconnection");
            onMain(() -> {
                require(!button(replacement, "upload").isEnabled(), "Expired access enabled duplicate upload");
                require(label("drive_reconnect").contentEquals(button(replacement, "share").getText()),
                        "Expired access offered to share without reconnection");
                Field field = replacement.getClass().getDeclaredField("linkState");
                field.setAccessible(true);
                DriveDeliveryActivity.LinkState state = (DriveDeliveryActivity.LinkState) field.get(replacement);
                String uri = intent.getStringExtra("video");
                PrivateDriveReceipt.Completed upload = state.privateReceipt.forVideo(uri);
                require(upload != null && "SyntheticFile".equals(upload.fileId()) && upload.token() == null,
                        "Expired access lost upload or kept rejected token");
                require(state.review.forVideo(uri) == null, "Rejected permission created a share receipt");
                // Actual reconnect now verifies a durable account-bound journal;
                // prove that logic using only a synthetic provider transport, never OAuth.
                state.privateReceipt.clear();
                state.linkUi.setValue(null);
                state.upload(uri, "synthetic-renewed-not-a-credential", () -> {
                    String owner = DriveUploadJournal.hash("SyntheticOwner");
                    String digest = DriveUploadJournal.hash("synthetic-video");
                    DriveUploadJournal journal = new DriveUploadJournal(device.getTargetContext(), uri);
                    DriveUploadJournal.Entry entry = new DriveUploadJournal.Entry(owner, digest, 15,
                            "video/mp4", "SyntheticFile", null, true);
                    journal.save(entry);
                    DriveUploadJournal.Entry recovered = new DriveUploadJournal(device.getTargetContext(), uri).read();
                    require(entry.equals(recovered), "Durable receipt lost across journal reconstruction");
                    try {
                        recovered.verify(DriveUploadJournal.hash("OtherOwner"), digest, 15, "video/mp4");
                        throw new AssertionError("Cross-account recovery accepted");
                    } catch (java.io.IOException expected) { }
                    recovered.verify(owner, digest, 15, "video/mp4");
                    DriveVideoUpload.Transport fake = (method, endpoint, headers, body) -> {
                        require("GET".equals(method), "Recovery attempted provider mutation");
                        return new DriveVideoUpload.Response(200, null, null, "SyntheticFile", null,
                                null, null, "15", digest, true, null, "video/mp4", true, null);
                    };
                    require(DriveVideoUpload.verifiedComplete(fake, "SyntheticFile", 15, digest, "video/mp4"),
                            "Exact recovered provider file not verified");
                    journal.save(recovered.withPermission("INTENT"));
                    require("INTENT".equals(new DriveUploadJournal(device.getTargetContext(), uri).read().permission()),
                            "Ambiguous permission intent not durable");
                    return recovered.id();
                });
            });
            require(awaitText(label("drive_uploaded_private"), false), "Verified receipt did not reconnect");
            awaitLocalRecoveryNone(replacement);
            onMain(() -> {
                Field field = replacement.getClass().getDeclaredField("linkState");
                field.setAccessible(true);
                DriveDeliveryActivity.LinkState state = (DriveDeliveryActivity.LinkState) field.get(replacement);
                String uri = intent.getStringExtra("video");
                PrivateDriveReceipt.Completed renewed = state.privateReceipt.forVideo(uri);
                require(renewed != null && "SyntheticFile".equals(renewed.fileId())
                        && "synthetic-renewed-not-a-credential".equals(renewed.token()),
                        "Renewal did not restore the verified private receipt");
                require(!button(replacement, "upload").isEnabled(), "Renewal enabled a duplicate upload");
                require(state.review.forVideo(uri) == null, "Renewal created a public share review");
                require(label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                        "Renewal advertised that the private clip had already been shared");
            });
            device.waitForIdleSync();
            onMain(() -> require(shareConfirmation(replacement) == null, "Renewal opened public consent automatically"));
            onMain(() -> require(button(replacement, "share").isEnabled()
                    && button(replacement, "share").performClick(), "Could not confirm after renewal"));
            assertAndCancelConsent(replacement, intent);
            onMain(replacement::finish);
        } finally {
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
    }

    private void verifyReviewSharesOnlyTheConfirmedLink(Intent intent) throws Exception {
        String viewingLink = "https://drive.google.com/file/d/SyntheticFile/view";
        Activity screen = device.startActivitySync(intent);
        AtomicReference<Intent> chosen = new AtomicReference<>();
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent launch) {
                if (!Intent.ACTION_CHOOSER.equals(launch.getAction())) return null;
                chosen.set(launch.getParcelableExtra(Intent.EXTRA_INTENT));
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        device.addMonitor(monitor);
        try {
            onMain(() -> {
                Method ready = screen.getClass().getDeclaredMethod("onSharedLinkReady", String.class);
                ready.setAccessible(true);
                android.app.Dialog options = (android.app.Dialog) ready.invoke(screen, viewingLink);
                android.view.View qr = options.findViewById(android.R.id.button3);
                require(qr == null || qr.getVisibility() != android.view.View.VISIBLE,
                        "QR was offered without a QR item");
            });
            require(awaitText(reviewMessage(intent, android.text.BidiFormatter.getInstance()
                    .unicodeWrap(viewingLink, android.text.TextDirectionHeuristics.LTR)), false),
                    "Options did not identify the reviewed video and exact viewing link");
            require(awaitText(label("drive_share_link"), true), "Could not tap Share link");
            device.waitForIdleSync();
            Intent payload = chosen.get();
            require(payload != null && Intent.ACTION_SEND.equals(payload.getAction()), "No manual share intent");
            require("text/plain".equals(payload.getType()) && viewingLink.equals(payload.getStringExtra(Intent.EXTRA_TEXT)),
                    "Share did not carry the confirmed Drive link");
            require(!payload.hasExtra(Intent.EXTRA_STREAM) && payload.getClipData() == null,
                    "Share included the private local video");
            awaitLocalRecoveryNone(screen);
            onMain(() -> {
                require(label("drive_link_options").contentEquals(button(screen, "share").getText()),
                        "Leaving share discarded the confirmed link");
                require(button(screen, "share").isEnabled() && button(screen, "share").performClick(),
                        "Could not reopen link options");
            });
            require(awaitText(label("drive_copy_link"), true), "Could not tap Copy link");
            require(awaitText(label("drive_link_copied"), false), "Copy did not report completion");
            onMain(() -> {
                android.content.ClipboardManager clipboard =
                        screen.getSystemService(android.content.ClipboardManager.class);
                android.content.ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
                require(clip != null && clip.getItemCount() == 1
                        && viewingLink.contentEquals(clip.getItemAt(0).getText())
                        && clip.getItemAt(0).getUri() == null, "Clipboard did not contain only the viewing link");
            });
        } finally {
            device.removeMonitor(monitor);
            onMain(screen::finish);
        }
    }

    private androidx.appcompat.app.AlertDialog shareConfirmation(Activity activity) throws Exception {
        Field field = activity.getClass().getDeclaredField("activeShareConfirmation");
        field.setAccessible(true);
        return (androidx.appcompat.app.AlertDialog) field.get(activity);
    }

    private void assertAndCancelConsent(Activity activity, Intent intent) throws Exception {
        device.waitForIdleSync();
        onMain(() -> {
            androidx.appcompat.app.AlertDialog dialog = shareConfirmation(activity);
            require(dialog != null && dialog.isShowing(), "Share button did not show production consent dialog");
            android.widget.TextView message = dialog.findViewById(android.R.id.message);
            require(message != null && message.isShown(), "Production consent message is not visible");
            String expected = reviewMessage(intent, label("drive_anyone_confirmation"));
            require(expected.contentEquals(message.getText()), "Production consent message differs from reviewed video and consent: " + message.getText());
            Button cancel = dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
            require(cancel != null && cancel.isShown() && cancel.isEnabled()
                    && device.getTargetContext().getString(android.R.string.cancel).contentEquals(cancel.getText())
                    && cancel.performClick(), "Actual production consent cannot be cancelled");
        });
        device.waitForIdleSync();
        onMain(() -> require(shareConfirmation(activity) == null, "Dismissed production consent reference retained"));
    }

    private String reviewMessage(Intent intent, String detail) {
        Context context = device.getTargetContext();
        int id = context.getResources().getIdentifier("drive_review_video", "string", context.getPackageName());
        return context.getString(id, android.text.BidiFormatter.getInstance().unicodeWrap(intent.getStringExtra("label")))
                + "\n\n" + detail;
    }

    private String label(String name) {
        Context context = device.getTargetContext();
        return context.getString(context.getResources().getIdentifier(name, "string", context.getPackageName()));
    }

    private boolean awaitText(String text, boolean click) throws InterruptedException {
        for (int i = 0; i < 40; ++i) {
            AccessibilityNodeInfo root = device.getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
                    if (text.contentEquals(node.getText() == null ? "" : node.getText())
                            && (!click || (node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)))) {
                        return true;
                    }
                }
            }
            Thread.sleep(100);
        }
        return false;
    }

    /** Observe the production local-proof completion, not the UI button under test.
     * This runs only for the disposable, unadmitted synthetic video; no provider call. */
    private void awaitLocalRecoveryNone(Activity activity) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 10000;
        AtomicReference<DriveSyncQueue.ReconnectStatus> observed = new AtomicReference<>();
        do {
            onMain(() -> {
                require(!activity.isFinishing() && !activity.isDestroyed(), "Drive proof lost its actual Activity");
                DriveSyncQueue.ReconnectStatus actual = localRecoveryStatus(activity);
                if (actual == null) {
                    require(!button(activity, "upload").isEnabled() && !button(activity, "share").isEnabled(),
                            "Manual actions enabled while local recovery status is unknown");
                } else {
                    require(actual == DriveSyncQueue.ReconnectStatus.NONE,
                            "Unadmitted synthetic video unexpectedly has local recovery state: " + actual);
                }
                observed.set(actual);
            });
            if (observed.get() != null) {
                String selected = activity.getIntent().getStringExtra("video");
                require(DriveSyncNativeRunner.queue(device.getTargetContext()).localReconnectStatus(selected)
                                == DriveSyncQueue.ReconnectStatus.NONE,
                        "Observed completion does not match exact selected URI local state");
                return;
            }
            Thread.sleep(50);
        } while (android.os.SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Selected URI's local recovery proof did not complete");
    }

    private static DriveSyncQueue.ReconnectStatus localRecoveryStatus(Activity activity) throws ReflectiveOperationException {
        Field helperField = activity.getClass().getDeclaredField("reconnectUi");
        helperField.setAccessible(true);
        Object helper = helperField.get(activity);
        require(helper != null, "Production local recovery UI missing");
        Field videoField = helper.getClass().getDeclaredField("video");
        videoField.setAccessible(true);
        require(activity.getIntent().getStringExtra("video").equals(videoField.get(helper)),
                "Recovery proof used a different selected video");
        Field statusField = helper.getClass().getDeclaredField("status");
        statusField.setAccessible(true);
        return (DriveSyncQueue.ReconnectStatus) statusField.get(helper);
    }

    private static Button button(Activity activity, String name) throws ReflectiveOperationException {
        Field field = activity.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (Button) field.get(activity);
    }

    private interface Check { void run() throws Exception; }
    private void onMain(Check check) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        device.runOnMainSync(() -> {
            try { check.run(); } catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class RecreationObserver implements Application.ActivityLifecycleCallbacks {
        private final Activity before;
        private final AtomicReference<Activity> after;
        private final CountDownLatch resumed;
        RecreationObserver(Activity before, AtomicReference<Activity> after, CountDownLatch resumed) {
            this.before = before; this.after = after; this.resumed = resumed;
        }
        @Override public void onActivityResumed(Activity a) {
            if (a != before && ACTIVITY.equals(a.getClass().getName())) { after.set(a); resumed.countDown(); }
        }
        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        @Override public void onActivityDestroyed(Activity a) {}
    }
}
