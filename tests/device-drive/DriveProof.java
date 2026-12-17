package com.alroy.beatdrop.driveproof;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.ListView;
import android.widget.TextView;
import android.view.View;
import android.view.ViewParent;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class DriveProof extends Instrumentation {
    private static final String ACTIVITY = "com.alroy.beatdrop.DriveDeliveryActivity";
    private static final String LINK = "https://drive.google.com/file/d/Synthetic/view";
    private Bundle args;

    @Override public void onCreate(Bundle arguments) { args = arguments; start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Uri video = null;
        try {
            Context context = getTargetContext();
            ContentValues row = new ContentValues();
            row.put(MediaStore.Video.Media.DISPLAY_NAME, "BeatDrop-DriveProof-Synthetic.mp4");
            row.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            row.put(MediaStore.Video.Media.IS_PENDING, 1);
            video = context.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, row);
            require(video != null, "Synthetic MediaStore insert failed");
            try (OutputStream out = context.getContentResolver().openOutputStream(video)) {
                out.write(Base64.decode(args.getString("fixture"), Base64.DEFAULT));
            }
            ContentValues published = new ContentValues();
            published.put(MediaStore.Video.Media.IS_PENDING, 0);
            context.getContentResolver().update(video, published, null, null);
            Intent intent = new Intent().setClassName(context.getPackageName(), ACTIVITY)
                    .putExtra("video", video.toString()).putExtra("label", "Synthetic Drive proof")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            verifyBacklogFileShareReview(video);
            verifyCancelledAuthorizationAfterRecreation(intent);
            verifyPrivateUploadAfterRecreation(intent);
            verifyCreatingLinkAfterRecreation(intent, false);
            verifyCreatingLinkAfterRecreation(intent, true);
            verifyInFlightUploadAfterRecreation(intent);
            verifyPrivateUploadRetry(intent, 404);
            verifyPrivateUploadRetry(intent, 503);
            verifyPrivateUploadRetry(intent, 401);
            Activity first = startActivitySync(intent);
            waitForIdleSync();
            onMain(() -> {
                Button share = button(first, "share");
                require(!share.isEnabled(), "Link available before synthetic success");
                require(button(first, "shareReadyLink").getVisibility() != View.VISIBLE,
                        "Share link visible before success");
                ViewParent parent = share.getParent();
                while (parent != null && !(parent instanceof ScrollView)) parent = parent.getParent();
                require(parent instanceof ScrollView, "Drive controls are not in scrollable content");
                Method success = first.getClass().getDeclaredMethod("onSharedLinkReady", String.class);
                success.setAccessible(true);
                Object dialog = success.invoke(first, LINK);
                Button copy = (Button) dialog.getClass().getMethod("getButton", int.class)
                        .invoke(dialog, DialogInterface.BUTTON_POSITIVE);
                require(copy != null && copy.isEnabled(), "Copy unavailable");
                copy.performClick();
                require(button(first, "shareReadyLink").isShown(), "Approved link share action missing");
            });
            ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
            boolean copied = false;
            for (int i = 0; i < 40 && !copied; ++i) {
                ClipData data = clipboard.getPrimaryClip();
                copied = data != null && LINK.contentEquals(data.getItemAt(0).getText());
                if (!copied) Thread.sleep(100);
            }
            require(copied, "Clipboard did not contain the exact synthetic link");
            clipboard.clearPrimaryClip();
            AtomicReference<Activity> next = new AtomicReference<>();
            CountDownLatch resumed = new CountDownLatch(1);
            Application app = first.getApplication();
            Application.ActivityLifecycleCallbacks observer = new RecreationObserver(first, next, resumed);
            onMain(() -> { app.registerActivityLifecycleCallbacks(observer); first.recreate(); });
            try {
                require(resumed.await(12, TimeUnit.SECONDS), "Delivery Activity did not recreate");
                AtomicReference<Intent> openedChooser = new AtomicReference<>();
                ActivityMonitor interceptChooser = new ActivityMonitor() {
                    @Override public ActivityResult onStartActivity(Intent outbound) {
                        if (!Intent.ACTION_CHOOSER.equals(outbound.getAction())) return null;
                        openedChooser.set(outbound);
                        return new ActivityResult(Activity.RESULT_CANCELED, null);
                    }
                };
                addMonitor(interceptChooser);
                try {
                    onMain(() -> button(next.get(), "shareReadyLink").performClick());
                    Intent chooser = openedChooser.get();
                    require(chooser != null, "Share button did not open Android chooser");
                    Intent payload = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                    require(payload != null && Intent.ACTION_SEND.equals(payload.getAction())
                            && "text/plain".equals(payload.getType())
                            && LINK.equals(payload.getStringExtra(Intent.EXTRA_TEXT))
                            && payload.getClipData() == null
                            && payload.getPackage() == null, "Chooser did not receive only the confirmed synthetic link");
                } finally {
                    removeMonitor(interceptChooser);
                }
                onMain(() -> {
                    require(button(next.get(), "share").isEnabled(), "Retained link unavailable");
                    require(button(next.get(), "share").getText().toString().equals(label("drive_link_options")),
                            "The retained link options are not labeled separately from sharing");
                    require(!button(next.get(), "upload").isEnabled(), "Recreated screen offered duplicate upload");
                    button(next.get(), "share").performClick();
                });
                require(awaitText("Use for pending QR", true), "Retained link did not offer its QR action");
                String prompt = getTargetContext().getString(getTargetContext().getResources().getIdentifier(
                        "drive_qr_confirmation", "string", getTargetContext().getPackageName()));
                require(awaitText(prompt, false), "Pending QR did not show its own consent prompt");
                require(awaitText(getTargetContext().getString(android.R.string.cancel), true),
                        "Pending QR confirmation could not be cancelled");
                onMain(() -> {
                    require(button(next.get(), "share").isEnabled(), "QR cancellation lost the chosen link");
                    next.get().finish();
                });
            } finally {
                onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
            }
            verifyQueueReload(context, video);
            verifyDisableQrExplainsDirectLinks(intent);
            result.putString("stream", "\nBEATDROP_DRIVE_PROOF_PASS\n");
        } catch (Throwable error) {
            result.putString("stream", "\nBEATDROP_DRIVE_PROOF_FAILED: " + error + "\n");
        } finally {
            if (video != null) getTargetContext().getContentResolver().delete(video, null, null);
        }
        finish(result.getString("stream", "").contains("BEATDROP_DRIVE_PROOF_PASS")
                ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void verifyDisableQrExplainsDirectLinks(Intent intent) throws Exception {
        Activity screen = startActivitySync(intent);
        waitForIdleSync();
        String video = intent.getStringExtra("video");
        SharedPreferences prefs = getTargetContext().getSharedPreferences("qr_resolver", Context.MODE_PRIVATE);
        String key = "entry:" + video;
        require(!prefs.contains(key), "Synthetic QR state already exists");
        String fixture = new org.json.JSONObject()
                .put("origin", "https://fixture.invalid").put("token", "a".repeat(43))
                .put("secret", "b".repeat(43)).put("reserved", true).put("published", true)
                .put("registrations", 1).toString();
        require(prefs.edit().putString(key, fixture).commit(), "Could not seed synthetic QR");
        try {
            onMain(() -> {
                Class<?> ui = screen.getClass().getClassLoader().loadClass("com.alroy.beatdrop.ResolverUi");
                Class<?> compat = screen.getClass().getClassLoader().loadClass("androidx.appcompat.app.AppCompatActivity");
                Method manage = ui.getDeclaredMethod("manage", compat, String.class);
                manage.setAccessible(true);
                manage.invoke(null, screen, video);
            });
            require(awaitText("Disable QR", true), "Expected the QR-specific action");
            require(awaitText("The QR stops working and pending registrations are removed. "
                            + "Direct Google Drive or Google Photos links already shared are not disabled.", false),
                    "The QR dialog did not explain which direct links remain valid");
            require(awaitText(getTargetContext().getString(android.R.string.cancel), true),
                    "Disable QR confirmation could not be canceled");
            require(fixture.equals(prefs.getString(key, null)), "Cancel changed the synthetic QR");
        } finally {
            prefs.edit().remove(key).commit();
            onMain(screen::finish);
        }
    }

    private static boolean containsVisibleStatus(View view, CharSequence expected) {
        if (view instanceof TextView text && text.isShown() && expected.toString().contentEquals(text.getText())) {
            return true;
        }
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsVisibleStatus(group.getChildAt(i), expected)) return true;
            }
        }
        return false;
    }

    private Button findBacklogPreview(View view) {
        if (view instanceof Button b && b.getText().toString().contains("Thumbnail proof clip")) return b;
        if (view instanceof android.view.ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                Button match = findBacklogPreview(parent.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    private void verifyBacklogThumbnail(Activity screen, Uri video) throws Exception {
        onMain(() -> {
            ClassLoader loader = screen.getClass().getClassLoader();
            Class<?> videoType = Class.forName("com.alroy.beatdrop.Backlog$Video", true, loader);
            Class<?> candidateType = Class.forName("com.alroy.beatdrop.Backlog$Candidate", true, loader);
            Class<?> entryType = Class.forName("com.alroy.beatdrop.Backlog$Entry", true, loader);
            Class<?> matchType = Class.forName("com.alroy.beatdrop.Backlog$Match", true, loader);
            Class<?> resultType = Class.forName("com.alroy.beatdrop.Backlog$ParseResult", true, loader);
            java.time.LocalDateTime time = java.time.LocalDateTime.parse("2026-01-01T12:34:56");
            Object entry = entryType.getConstructor(java.time.LocalDateTime.class,
                    java.time.LocalDateTime.class, String.class, boolean.class).newInstance(time, time, "", true);
            Object clip = videoType.getConstructor(String.class, String.class, java.time.Instant.class, long.class)
                    .newInstance(video.toString(), "Thumbnail proof clip", time.toInstant(java.time.ZoneOffset.UTC), 1000L);
            Object candidate = candidateType.getConstructor(videoType, long.class).newInstance(clip, 0L);
            Object match = matchType.getConstructor(entryType, java.util.List.class, boolean.class)
                    .newInstance(entry, java.util.List.of(candidate), false);
            Object secondEntry = entryType.getConstructor(java.time.LocalDateTime.class,
                    java.time.LocalDateTime.class, String.class, boolean.class)
                    .newInstance(time.plusMinutes(1), time.plusMinutes(1), "", true);
            Object otherClip = videoType.getConstructor(String.class, String.class, java.time.Instant.class, long.class)
                    .newInstance("content://media/external/video/media/9223372036854775807",
                            "Other time match", time.toInstant(java.time.ZoneOffset.UTC).plusSeconds(60), 1000L);
            Object otherCandidate = candidateType.getConstructor(videoType, long.class).newInstance(otherClip, 60L);
            Object ambiguous = matchType.getConstructor(entryType, java.util.List.class, boolean.class)
                    .newInstance(secondEntry, java.util.List.of(candidate, otherCandidate), false);
            Object clockEntry = entryType.getConstructor(java.time.LocalDateTime.class,
                    java.time.LocalDateTime.class, String.class, boolean.class)
                    .newInstance(time.plusMinutes(2), time.plusMinutes(2), "", true);
            Object clockGap = matchType.getConstructor(entryType, java.util.List.class, boolean.class)
                    .newInstance(clockEntry, java.util.List.of(), true);
            Object parsed = resultType.getConstructor(java.util.List.class, int.class)
                    .newInstance(java.util.List.of(entry, secondEntry, clockEntry), 0);
            Field field = screen.getClass().getDeclaredField("operation");
            field.setAccessible(true);
            Object operation = field.get(screen);
            Method begin = operation.getClass().getDeclaredMethod("begin");
            begin.setAccessible(true);
            Method render = screen.getClass().getDeclaredMethod("render", Object.class, resultType,
                    java.util.List.class, int.class, java.time.ZoneId.class);
            render.setAccessible(true);
            render.invoke(screen, begin.invoke(operation), parsed, java.util.List.of(match, ambiguous, clockGap),
                    2, java.time.ZoneId.of("UTC"));
            View decor = screen.getWindow().getDecorView();
            require(containsVisibleStatus(decor, "One time match. Review the clip before sharing."),
                    "Single Backlog candidate was presented without a review hint");
            require(containsVisibleStatus(decor, "2 time matches. Choose the right clip before sharing."),
                    "Ambiguous Backlog matches were not distinguished");
            require(containsVisibleStatus(decor, label("backlog_clock_change")),
                    "Backlog did not explain why the clock-change entry had no candidate");
            Button row = findBacklogPreview(screen.getWindow().getDecorView());
            require(row != null && row.getText().toString().contains("2026-01-01 12:34:56"),
                    "Candidate row did not show its date and time");
            require(row != null && row.getClass().getMethod("getIcon").invoke(row) != null,
                    "Candidate row did not render its thumbnail placeholder");
        });
        long deadline = android.os.SystemClock.uptimeMillis() + 10_000;
        var ready = new java.util.concurrent.atomic.AtomicBoolean();
        while (!ready.get() && android.os.SystemClock.uptimeMillis() < deadline) {
            onMain(() -> {
                Button row = findBacklogPreview(screen.getWindow().getDecorView());
                require(row != null && row.isEnabled(), "Thumbnail loading blocked the reviewed choice");
                ready.set(row.getClass().getMethod("getIcon").invoke(row)
                        instanceof android.graphics.drawable.BitmapDrawable);
            });
            if (!ready.get()) android.os.SystemClock.sleep(50);
        }
        require(ready.get(), "Synthetic Backlog clip did not render a local thumbnail");
    }

    private android.widget.EditText findPasteInput(View view, String hint) {
        if (view instanceof android.widget.EditText edit && edit.getHint() != null && hint.contentEquals(edit.getHint())) return edit;
        if (view instanceof android.view.ViewGroup parent) {
            for (int i = 0; i < parent.getChildCount(); i++) {
                android.widget.EditText match = findPasteInput(parent.getChildAt(i), hint);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void verifyManualBacklogPaste(Activity screen) throws Exception {
        String accepted = "13/12/2026, 22:18 - Me: 050-000-0001";
        onMain(() -> {
            Field imported = screen.getClass().getDeclaredField("imported");
            imported.setAccessible(true);
            Method open = screen.getClass().getDeclaredMethod("openPasteDialog");
            open.setAccessible(true);
            Object dialog = open.invoke(screen);
            View decor = ((android.view.Window) dialog.getClass().getMethod("getWindow").invoke(dialog)).getDecorView();
            android.widget.EditText editor = findPasteInput(decor, label("backlog_paste_hint"));
            require(editor != null && editor.getText().length() == 0 && imported.get(screen) == null,
                    "Paste opened with unexpected imported text");
            Method buttonMethod = dialog.getClass().getMethod("getButton", int.class);
            Button use = (Button) buttonMethod.invoke(dialog, DialogInterface.BUTTON_POSITIVE);
            use.performClick();
            require(editor.getError() != null && imported.get(screen) == null,
                    "Blank paste replaced the current input");
            editor.setText(accepted);
            use.performClick();
            require(accepted.equals(imported.get(screen)), "Explicit paste did not load the text for matching");
            Class<?> backlog = Class.forName("com.alroy.beatdrop.Backlog", true, screen.getClass().getClassLoader());
            Method parse = backlog.getDeclaredMethod("parse", String.class, boolean.class);
            parse.setAccessible(true);
            Object parsed = parse.invoke(null, imported.get(screen), true);
            var entries = (java.util.List<?>) parsed.getClass().getMethod("entries").invoke(parsed);
            require(entries.size() == 1, "Accepted synthetic paste did not parse one entry");

            Object cancel = open.invoke(screen);
            View cancelDecor = ((android.view.Window) cancel.getClass().getMethod("getWindow").invoke(cancel)).getDecorView();
            android.widget.EditText abandoned = findPasteInput(cancelDecor, label("backlog_paste_hint"));
            require(abandoned != null && abandoned.getText().length() == 0, "Reopened paste prefilled previous text");
            abandoned.setText("Another chat");
            ((Button) buttonMethod.invoke(cancel, DialogInterface.BUTTON_NEGATIVE)).performClick();
            require(accepted.equals(imported.get(screen)), "Cancel replaced the accepted paste");
            Field pick = screen.getClass().getDeclaredField("PICK");
            pick.setAccessible(true);
            Method result = screen.getClass().getDeclaredMethod("onActivityResult", int.class, int.class, Intent.class);
            result.setAccessible(true);
            java.io.File missing = new java.io.File(screen.getCacheDir(), "missing-" + java.util.UUID.randomUUID());
            result.invoke(screen, pick.getInt(null), Activity.RESULT_OK, new Intent().setData(Uri.fromFile(missing)));
        });
        Field worker = screen.getClass().getDeclaredField("worker");
        worker.setAccessible(true);
        ((java.util.concurrent.ExecutorService) worker.get(screen)).submit(() -> {})
                .get(5, java.util.concurrent.TimeUnit.SECONDS);
        waitForIdleSync();
        onMain(() -> {
            Field imported = screen.getClass().getDeclaredField("imported");
            imported.setAccessible(true);
            Field reading = screen.getClass().getDeclaredField("reading");
            reading.setAccessible(true);
            require(!reading.getBoolean(screen) && accepted.equals(imported.get(screen)),
                    "A failed TXT replacement lost the previously accepted chat");
        });
    }

    private void verifyBacklogFileShareReview(Uri video) throws Exception {
        Context context = getTargetContext();
        Activity screen = startActivitySync(new Intent().setClassName(context.getPackageName(),
                "com.alroy.beatdrop.BacklogActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        waitForIdleSync();
        AtomicReference<Intent> outbound = new AtomicReference<>();
        ActivityMonitor chooser = new ActivityMonitor() {
            @Override public ActivityResult onStartActivity(Intent intent) {
                if (!Intent.ACTION_CHOOSER.equals(intent.getAction())) return null;
                outbound.set(intent);
                return new ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        addMonitor(chooser);
        try {
            verifyManualBacklogPaste(screen);
            verifyBacklogThumbnail(screen, video);
            verifyBacklogBatchMarking(screen, video, outbound);
            for (boolean accept : new boolean[]{false, true}) {
                AtomicReference<ListView> actions = new AtomicReference<>();
                onMain(() -> {
                    Class<?> row = Class.forName("com.alroy.beatdrop.Backlog$Video", true,
                            screen.getClass().getClassLoader());
                    var constructor = row.getDeclaredConstructor(
                            String.class, String.class, java.time.Instant.class, long.class);
                    constructor.setAccessible(true);
                    Object clip = constructor.newInstance(video.toString(), "Confirmed synthetic clip",
                            java.time.Instant.parse("2026-01-01T23:34:56Z"), 1000L);
                    Method review = screen.getClass().getDeclaredMethod("reviewVideo", row, java.time.ZoneId.class);
                    review.setAccessible(true);
                    Object dialog = review.invoke(screen, clip, java.time.ZoneId.of("Asia/Tokyo"));
                    require(dialog != null, "Backlog rejected the synthetic MediaStore video URI");
                    actions.set((ListView) dialog.getClass().getMethod("getListView").invoke(dialog));
                });
                waitForIdleSync();
                onMain(() -> {
                    ListView list = actions.get();
                    require(list != null && list.isShown(), "Backlog review list was not shown");
                    for (int index = 0; index < list.getCount(); index++) {
                        if (!label("share_video").contentEquals(String.valueOf(list.getItemAtPosition(index)))) continue;
                        View row = list.getChildAt(index - list.getFirstVisiblePosition());
                        require(row != null && row.isShown(), "Backlog Share row is not visible");
                        require(list.performItemClick(row, index, list.getItemIdAtPosition(index)),
                                "Backlog Share row did not invoke its action");
                        return;
                    }
                    throw new AssertionError("Visible Backlog review list has no Share action");
                });
                require(awaitText(label("backlog_share_file_confirmation"), false), "Local file confirmation missing");
                String title = context.getString(context.getResources().getIdentifier(
                        "library_review_title", "string", context.getPackageName()), "Confirmed synthetic clip", "2026-01-02 08:34:56");
                require(awaitText(title, false), "Confirmation did not identify the reviewed video");
                require(outbound.get() == null, "Backlog opened a chooser before confirmation");
                String choice = accept ? label("backlog_open_share_menu") : context.getString(android.R.string.cancel);
                require(awaitText(choice, true), "Could not act on Backlog confirmation");
                waitForIdleSync();
                if (!accept) require(outbound.get() == null, "Cancel opened the Android chooser");
            }
            Intent launched = outbound.get();
            require(launched != null, "Explicit confirmation did not open the chooser");
            Intent payload = launched.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            require(payload != null && Intent.ACTION_SEND.equals(payload.getAction())
                    && "video/*".equals(payload.getType()) && payload.getPackage() == null
                    && video.equals(payload.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class))
                    && payload.getClipData() != null && payload.getClipData().getItemCount() == 1,
                    "Chooser did not receive only the reviewed synthetic video");
        } finally {
            removeMonitor(chooser);
            onMain(screen::finish);
        }
    }

    private void verifyBacklogBatchMarking(Activity screen, Uri video,
            AtomicReference<Intent> outbound) throws Exception {
        var prefs = screen.getSharedPreferences("local_video_marks", Context.MODE_PRIVATE);
        String key = "marked_video_uris";
        var before = new java.util.LinkedHashSet<>(prefs.getStringSet(key, java.util.Set.of()));
        require(!before.contains(video.toString()), "Synthetic video was already marked");
        ContentValues row = new ContentValues();
        row.put(MediaStore.Video.Media.DISPLAY_NAME, "BeatDrop-Excluded-Synthetic.mp4");
        row.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        row.put(MediaStore.Video.Media.IS_PENDING, 1);
        var resolver = screen.getContentResolver();
        Uri excluded = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, row);
        require(excluded != null && !excluded.equals(video), "Could not create second synthetic clip");
        try {
            try (OutputStream output = resolver.openOutputStream(excluded)) {
                require(output != null, "Could not write second synthetic clip");
                output.write(Base64.decode(args.getString("fixture"), Base64.DEFAULT));
            }
            ContentValues published = new ContentValues();
            published.put(MediaStore.Video.Media.IS_PENDING, 0);
            resolver.update(excluded, published, null, null);
            onMain(() -> {
                Method add = screen.getClass().getDeclaredMethod("addToBatch", String.class, String.class);
                add.setAccessible(true);
                add.invoke(screen, video.toString(), "One reviewed clip");
                add.invoke(screen, video.toString(), "Duplicate chat match");
                add.invoke(screen, "https://example.invalid/cloud.mp4", "Cloud-only match");
                add.invoke(screen, excluded.toString(), "Clip to exclude");
            });
            int reviewId = screen.getResources().getIdentifier("backlog_review_batch", "string", screen.getPackageName());
            String review = screen.getString(reviewId, 2);
            require(awaitText(review, false), "Review did not count exactly two distinct local videos");
            openBacklogBatchAndUncheck(screen, 0, 1);
            require(awaitText("One reviewed clip", false), "Reviewed clip missing from confirmation");
            require(awaitText(screen.getString(android.R.string.cancel), true), "Could not cancel batch review");
            require(!prefs.getStringSet(key, java.util.Set.of()).contains(video.toString()) && outbound.get() == null,
                    "Cancel marked a video or opened a destination");
            openBacklogBatchAndUncheck(screen, 1);
            require(awaitText("Clip to exclude", false), "Second reviewed clip missing");
            require(awaitText(label("backlog_mark_batch"), true), "Could not approve batch review");
            waitForIdleSync();
            var expected = new java.util.LinkedHashSet<>(before);
            expected.add(video.toString());
            require(prefs.getStringSet(key, java.util.Set.of()).equals(expected) && outbound.get() == null,
                    "Approval failed to mark only the reviewed clip or opened a destination");
        } finally {
            prefs.edit().putStringSet(key, before).commit();
            resolver.delete(excluded, null, null);
        }
    }

    private void openBacklogBatchAndUncheck(Activity screen, int... rows) throws Exception {
        AtomicReference<Button> approve = new AtomicReference<>();
        onMain(() -> {
            Method show = screen.getClass().getDeclaredMethod("reviewBatch");
            show.setAccessible(true);
            Object dialog = show.invoke(screen);
            ListView list = (ListView) dialog.getClass().getMethod("getListView").invoke(dialog);
            approve.set((Button) dialog.getClass().getMethod("getButton", int.class)
                    .invoke(dialog, DialogInterface.BUTTON_POSITIVE));
            list.post(() -> {
                for (int row : rows) list.performItemClick(list.getChildAt(row), row, list.getItemIdAtPosition(row));
            });
        });
        waitForIdleSync();
        onMain(() -> require(approve.get().isEnabled() == (rows.length == 1),
                "Approval state did not match the remaining selection"));
    }

    private void verifyPrivateUploadRetry(Intent intent, int initialStatus) throws Exception {
        Activity screen = startActivitySync(intent);
        waitForIdleSync();
        String video = intent.getStringExtra("video");
        var begins = new java.util.concurrent.atomic.AtomicInteger();
        var interruptions = new java.util.concurrent.atomic.AtomicInteger();
        boolean expires = initialStatus == 404 || initialStatus == 401;
        var chunks = new java.util.concurrent.atomic.AtomicInteger();
        var fixtureFailure = new AtomicReference<Throwable>();
        try {
            onMain(() -> {
                ClassLoader loader = screen.getClass().getClassLoader();
                Class<?> protocol = Class.forName("com.alroy.beatdrop.DriveVideoUpload", true, loader);
                Class<?> transportType = Class.forName(protocol.getName() + "$Transport", true, loader);
                Class<?> responseType = Class.forName(protocol.getName() + "$Response", true, loader);
                var response = responseType.getDeclaredConstructor(
                        int.class, String.class, String.class, String.class);
                response.setAccessible(true);
                String sessionUrl = "https://www.googleapis.com/upload/drive/v3/files?upload_id=";
                Object transport = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{transportType},
                        (proxy, method, inputs) -> {
                            String url = inputs[1].toString();
                            byte[] payload = (byte[]) inputs[3];
                            if ("POST".equals(inputs[0])) {
                                require(url.endsWith("uploadType=resumable&fields=id"),
                                        "Explicit retry did not start a private upload");
                                begins.incrementAndGet();
                                return response.newInstance(200, sessionUrl + "fresh", null, null);
                            }
                            if (url.equals(sessionUrl + "expired")) {
                                if (interruptions.getAndIncrement() == 0) {
                                    require(payload.length == 0, "Initial recovery attempt skipped the status query");
                                    return response.newInstance(initialStatus, null, null, null);
                                }
                                require(!expires, "Expired session was reused");
                                if (payload.length == 0) {
                                    return response.newInstance(308, null, "bytes=0-7", null);
                                }
                                String range = ((java.util.Map<?, ?>) inputs[2]).get("Content-Range").toString();
                                require(range.startsWith("bytes 8-"), "Resume resent acknowledged bytes");
                                chunks.incrementAndGet();
                                return response.newInstance(201, null, null, "Synthetic");
                            }
                            require(url.equals(sessionUrl + "fresh"), "Unexpected synthetic session");
                            if (payload.length == 0) return response.newInstance(308, null, null, null);
                            chunks.incrementAndGet();
                            return response.newInstance(201, null, null, "Synthetic");
                        });
                Field holderField = screen.getClass().getDeclaredField("linkState");
                holderField.setAccessible(true);
                Object holder = holderField.get(screen);
                Field activeVideo = holder.getClass().getDeclaredField("uploadVideo");
                activeVideo.setAccessible(true);
                activeVideo.set(holder, video);
                Field sessionField = holder.getClass().getDeclaredField("uploadSession");
                sessionField.setAccessible(true);
                var session = sessionField.getType().getDeclaredConstructor(java.net.URI.class, String.class, long.class);
                session.setAccessible(true);
                long size;
                try (var media = screen.getContentResolver().openAssetFileDescriptor(Uri.parse(video), "r")) {
                    require(media != null && media.getLength() > 0, "Synthetic video has unknown size");
                    size = media.getLength();
                }
                sessionField.set(holder, session.newInstance(java.net.URI.create(sessionUrl + "expired"),
                        "video/mp4", size));
                Class<?> transferType = Class.forName(ACTIVITY + "$PrivateTransfer", true, loader);
                Method uploadOne = screen.getClass().getDeclaredMethod("uploadOne",
                        android.content.ContentResolver.class, String.class, String.class, transportType, holder.getClass());
                uploadOne.setAccessible(true);
                Object transfer = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{transferType},
                        (proxy, method, inputs) -> {
                            try {
                                return uploadOne.invoke(null, screen.getContentResolver(), video, "Synthetic", transport, holder);
                            } catch (java.lang.reflect.InvocationTargetException failure) {
                                Throwable cause = failure.getCause();
                                if (!(cause instanceof java.io.IOException)) fixtureFailure.set(cause);
                                if (cause instanceof java.io.IOException) throw cause;
                                throw new java.io.IOException("Fixture transfer failed");
                            }
                        });
                Method begin = holder.getClass().getDeclaredMethod("upload", String.class, String.class, transferType);
                begin.setAccessible(true);
                // Replace only the Google authorization entry in this fixture; retain the real worker and rendering.
                button(screen, "upload").setOnClickListener(ignored -> {
                    try { begin.invoke(holder, video, "noncredential-fixture", transfer); }
                    catch (ReflectiveOperationException failure) { fixtureFailure.set(failure); }
                });
                button(screen, "upload").performClick();
            });
            require(awaitText(label(initialStatus == 401 ? "drive_upload_reconnect" : "drive_upload_failed"), false),
                    "Interrupted upload did not render the expected recovery state");
            waitForIdleSync();
            onMain(() -> {
                require(fixtureFailure.get() == null, "Synthetic worker failed before the expected HTTP response");
                require(interruptions.get() == 1 && begins.get() == 0 && chunks.get() == 0,
                        "Error response retried without a second tap");
                Button upload = button(screen, "upload");
                require(upload.isEnabled() && label(expires ? "drive_upload_private" : "drive_resume_upload").contentEquals(upload.getText()),
                        "Wrong recovery action was shown");
                require(!button(screen, "share").isEnabled(), "Interrupted session enabled link creation");
                if (initialStatus == 401) {
                    try {
                        Field state = screen.getClass().getDeclaredField("linkState");
                        state.setAccessible(true);
                        Object holder = state.get(screen);
                        Field token = holder.getClass().getDeclaredField("uploadToken");
                        token.setAccessible(true);
                        require(token.get(holder) == null, "Expired authorization was kept for retry");
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError("Could not verify stale token removal", error);
                    }
                }
                upload.performClick();
            });
            long deadline = android.os.SystemClock.uptimeMillis() + 12_000;
            var complete = new java.util.concurrent.atomic.AtomicBoolean();
            while (!complete.get() && android.os.SystemClock.uptimeMillis() < deadline) {
                onMain(() -> complete.set(button(screen, "share").isEnabled()));
                if (!complete.get()) android.os.SystemClock.sleep(50);
            }
            onMain(() -> {
                require(fixtureFailure.get() == null && complete.get() && begins.get() == (expires ? 1 : 0) && chunks.get() == 1
                                && interruptions.get() == (expires ? 1 : 3),
                        "Explicit retry did not finish the expected private session");
                require(button(screen, "shareReadyLink").getVisibility() != View.VISIBLE,
                        "Explicit private retry exposed a public link");
            });
        } finally {
            onMain(screen::finish);
        }
    }

    private void verifyInFlightUploadAfterRecreation(Intent intent) throws Exception {
        verifyInFlightUploadAfterRecreation(intent, false);
        waitForIdleSync();
        verifyInFlightUploadAfterRecreation(intent, true);
    }

    private void verifyInFlightUploadAfterRecreation(Intent intent, boolean fails) throws Exception {
        Activity original = startActivitySync(intent);
        waitForIdleSync();
        Application app = original.getApplication();
        AtomicReference<Activity> next = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Application.ActivityLifecycleCallbacks observer = new RecreationObserver(original, next, resumed);
        try {
            onMain(() -> {
                Field holderField = original.getClass().getDeclaredField("linkState");
                holderField.setAccessible(true);
                Object holder = holderField.get(original);
                ClassLoader loader = original.getClass().getClassLoader();
                Class<?> transferType = Class.forName(ACTIVITY + "$PrivateTransfer", true, loader);
                Object transfer = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{transferType},
                        (proxy, method, inputs) -> {
                            started.countDown();
                            if (!release.await(15, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture timed out");
                            if (fails) throw new java.io.IOException("Synthetic interrupted transfer");
                            return "Synthetic";
                        });
                Method begin = holder.getClass().getDeclaredMethod("upload", String.class, String.class, transferType);
                begin.setAccessible(true);
                begin.invoke(holder, intent.getStringExtra("video"), "noncredential-fixture", transfer);
                app.registerActivityLifecycleCallbacks(observer);
                original.recreate();
            });
            require(started.await(12, TimeUnit.SECONDS), "Private upload worker did not start");
            require(resumed.await(12, TimeUnit.SECONDS), "In-flight upload Activity did not recreate");
            onMain(() -> {
                Activity replacement = next.get();
                require(!button(replacement, "upload").isEnabled(), "Recreation reoffered an active upload");
                require(!button(replacement, "share").isEnabled(), "Link action began before private upload finished");
            });
            release.countDown();
            long deadline = android.os.SystemClock.uptimeMillis() + 12_000;
            AtomicReference<Boolean> complete = new AtomicReference<>(false);
            while (!complete.get() && android.os.SystemClock.uptimeMillis() < deadline) {
                onMain(() -> complete.set(button(next.get(), fails ? "upload" : "share").isEnabled()));
                if (!complete.get()) android.os.SystemClock.sleep(50);
            }
            require(complete.get(), "Private result was not rendered by the replacement Activity");
            onMain(() -> {
                Activity replacement = next.get();
                if (fails) {
                    require(button(replacement, "upload").isEnabled(), "Interrupted upload could not be retried");
                    require(!button(replacement, "share").isEnabled(), "A failed upload offered link creation");
                    require(containsVisibleStatus(replacement.getWindow().getDecorView(), label("drive_upload_failed")),
                            "Replacement Activity did not show the upload failure");
                    replacement.finish();
                    return;
                }
                require(!button(replacement, "upload").isEnabled(), "Finished upload was offered again");
                require(label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                        "The only next action should be explicit link creation");
                require(button(replacement, "shareReadyLink").getVisibility() != View.VISIBLE,
                        "A private transfer unexpectedly exposed a link");
                replacement.finish();
            });
        } finally {
            release.countDown();
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
    }

    private void verifyPrivateUploadAfterRecreation(Intent intent) throws Exception {
        Activity original = startActivitySync(intent);
        waitForIdleSync();
        Application app = original.getApplication();
        AtomicReference<Activity> next = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        Application.ActivityLifecycleCallbacks observer = new RecreationObserver(original, next, resumed);
        try {
            onMain(() -> {
                Method complete = original.getClass().getDeclaredMethod(
                        "onPrivateUploadReady", String.class, String.class);
                complete.setAccessible(true);
                complete.invoke(original, "Synthetic", "noncredential-fixture");
                app.registerActivityLifecycleCallbacks(observer);
                original.recreate();
            });
            require(resumed.await(12, TimeUnit.SECONDS), "Private upload screen did not recreate");
            onMain(() -> {
                Activity replacement = next.get();
                require(!button(replacement, "upload").isEnabled(), "Private upload was offered twice");
                Button share = button(replacement, "share");
                require(share.isEnabled() && share.getText().toString().equals(label("drive_create_link")),
                        "Private upload no longer permits explicit link creation");
                require(button(replacement, "shareReadyLink").getVisibility() != View.VISIBLE,
                        "Private upload unexpectedly exposed a share link");
                replacement.finish();
            });
        } finally {
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
    }

    private void verifyCreatingLinkAfterRecreation(Intent intent, boolean fails) throws Exception {
        Activity original = startActivitySync(intent);
        waitForIdleSync();
        Application app = original.getApplication();
        AtomicReference<Activity> next = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Application.ActivityLifecycleCallbacks observer = new RecreationObserver(original, next, resumed);
        try {
            onMain(() -> {
                Method ready = original.getClass().getDeclaredMethod("onPrivateUploadReady", String.class, String.class);
                ready.setAccessible(true);
                ready.invoke(original, "Synthetic", "noncredential-fixture");
                Field holderField = original.getClass().getDeclaredField("linkState");
                holderField.setAccessible(true);
                Object holder = holderField.get(original);
                ClassLoader loader = original.getClass().getClassLoader();
                Class<?> transferType = Class.forName(ACTIVITY + "$LinkTransfer", true, loader);
                Object transfer = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{transferType},
                        (proxy, method, inputs) -> {
                            calls.incrementAndGet();
                            started.countDown();
                            if (!release.await(15, TimeUnit.SECONDS)) throw new java.io.IOException("Fixture timed out");
                            if (fails) throw new java.io.IOException("Synthetic link permission failure");
                            return LINK;
                        });
                Method begin = holder.getClass().getDeclaredMethod("createLink", String.class, transferType);
                begin.setAccessible(true);
                begin.invoke(holder, intent.getStringExtra("video"), transfer);
                begin.invoke(holder, intent.getStringExtra("video"), transfer);
                app.registerActivityLifecycleCallbacks(observer);
                original.recreate();
            });
            require(started.await(12, TimeUnit.SECONDS), "Link creation worker did not start");
            require(resumed.await(12, TimeUnit.SECONDS), "Link creation screen did not recreate");
            onMain(() -> {
                Activity replacement = next.get();
                require(!button(replacement, "share").isEnabled(), "Rotation offered duplicate link creation");
                require(!button(replacement, "upload").isEnabled(), "Rotation offered duplicate private upload");
                require(button(replacement, "shareReadyLink").getVisibility() != View.VISIBLE,
                        "Share became available before link creation completed");
            });
            release.countDown();
            require(awaitText(label(fails ? "drive_link_failed" : "drive_copy_link"), false),
                    "Link outcome was not available on the new screen");
            onMain(() -> {
                Activity replacement = next.get();
                require(calls.get() == 1, "More than one share permission attempt was made");
                require(!button(replacement, "upload").isEnabled(), "Private upload was not retained");
                if (fails) {
                    require(button(replacement, "shareReadyLink").getVisibility() != View.VISIBLE,
                            "Failed link creation nevertheless exposed a link");
                    require(button(replacement, "share").isEnabled()
                                    && label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                            "Failed link creation did not offer the explicit link retry");
                } else {
                    require(button(replacement, "shareReadyLink").isShown(),
                            "Completed link did not enable sharing");
                }
                replacement.finish();
            });
        } finally {
            release.countDown();
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
        waitForIdleSync();
    }

    private void verifyCancelledAuthorizationAfterRecreation(Intent intent) throws Exception {
        Activity original = startActivitySync(intent);
        waitForIdleSync();
        Application app = original.getApplication();
        AtomicReference<Activity> next = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        Application.ActivityLifecycleCallbacks observer = new RecreationObserver(original, next, resumed);
        try {
            onMain(() -> {
                Field awaiting = original.getClass().getDeclaredField("awaitingConsent");
                awaiting.setAccessible(true);
                awaiting.setBoolean(original, true);
                app.registerActivityLifecycleCallbacks(observer);
                original.recreate();
            });
            require(resumed.await(12, TimeUnit.SECONDS), "Pending consent screen did not recreate");
            onMain(() -> {
                Activity replacement = next.get();
                require(!button(replacement, "upload").isEnabled(), "Duplicate authorization offered during result wait");
                Method callback = replacement.getClass().getDeclaredMethod("onAuthorizationResult", int.class, Intent.class);
                callback.setAccessible(true);
                callback.invoke(replacement, Activity.RESULT_CANCELED, null);
                require(button(replacement, "upload").isEnabled(), "Consent cancellation did not restore upload");
                require(!button(replacement, "share").isEnabled(), "Cancelled application could share");
                require(button(replacement, "shareReadyLink").getVisibility() != View.VISIBLE,
                        "Cancelled application revealed share link");
                replacement.finish();
            });
        } finally {
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
        waitForIdleSync();
    }

    private void verifyQueueReload(Context context, Uri video) throws Exception {
        SharedPreferences queue = context.getSharedPreferences("delivery_queue", Context.MODE_PRIVATE);
        require(!queue.contains("items"), "This proof requires a clean emulator queue");
        String unreadable = "[synthetic invalid fixture";
        require(queue.edit().putString("items", unreadable).commit(), "Could not seed synthetic queue");
        Activity activity = null;
        AtomicReference<Intent> unexpected = new AtomicReference<>();
        ActivityMonitor outbound = new ActivityMonitor() {
            @Override public ActivityResult onStartActivity(Intent intent) {
                unexpected.set(intent);
                return new ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        try {
            activity = startActivitySync(new Intent().setClassName(context.getPackageName(),
                    "com.alroy.beatdrop.QueueActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitForIdleSync();
            Activity screen = activity;
            addMonitor(outbound);
            onMain(() -> {
                Field statusField = screen.getClass().getDeclaredField("status");
                statusField.setAccessible(true);
                require(((TextView) statusField.get(screen)).getAccessibilityLiveRegion()
                        == View.ACCESSIBILITY_LIVE_REGION_POLITE, "Queue result is not announced politely");
            });
            require(awaitText(label("queue_error"), false), "Unreadable queue error was not rendered");
            require(awaitText(label("queue_retry_read"), true), "Reload button was not operable");
            require(awaitText(label("queue_error"), false), "Reload misreported the still unreadable queue");
            require(unreadable.equals(queue.getString("items", "")), "Reload changed the unreadable item data");
            String draft = new org.json.JSONArray().put(new org.json.JSONObject()
                    .put("video", video.toString()).put("number", "+15550100100").put("link", LINK)
                    .put("message", LINK).put("state", "READY")).toString();
            require(queue.edit().putString("items", draft).commit(), "Could not seed the synthetic draft");
            require(awaitText(label("queue_retry_read"), true), "Queue did not reload the saved draft");
            require(awaitText(label("queue_hint"), false), "The restored draft list was not rendered");
            onMain(() -> {
                Field listField = screen.getClass().getDeclaredField("list");
                listField.setAccessible(true);
                ListView list = (ListView) listField.get(screen);
                require(list.getCount() == 1 && list.getChildAt(0) != null, "Synthetic draft row missing");
                require(list.performItemClick(list.getChildAt(0), 0, 0), "Could not open draft details");
            });
            String cancelDraft = label("queue_cancel_item");
            require(awaitText(cancelDraft, true), "Cancel draft action did not open its confirmation");
            require(queue.edit().putString("items", unreadable).commit(), "Could not make saved list unreadable");
            require(awaitText(context.getString(android.R.string.ok), true), "Could not confirm synthetic cancellation");
            require(awaitText(label("queue_error"), false), "Save failure was not visible in the queue");
            require(unreadable.equals(queue.getString("items", "")), "Failed cancellation edited the stored queue");
            String empty = "[]";
            require(queue.edit().putString("items", empty).commit(), "Could not restore synthetic empty queue");
            require(awaitText(label("queue_retry_read"), true), "Queue could not be reloaded after recovery");
            require(awaitText(label("queue_empty"), false), "Recovered empty state was not rendered");
            onMain(() -> require(!button(screen, "retry").isShown(), "Reload remained visible after recovery"));
            require(empty.equals(queue.getString("items", "")), "Reload changed recovered data");
            org.json.JSONArray many = new org.json.JSONArray();
            for (int index = 0; index < 24; index++) {
                many.put(new org.json.JSONObject().put("video", video.toString())
                        .put("number", "+" + (15550100200L + index)).put("link", LINK)
                        .put("message", LINK).put("state", "READY"));
            }
            require(queue.edit().putString("items", many.toString()).commit(), "Could not seed synthetic list");
            Field listField = screen.getClass().getDeclaredField("list");
            listField.setAccessible(true);
            java.lang.reflect.Method render = screen.getClass().getDeclaredMethod("render");
            render.setAccessible(true);
            ListView queueList = (ListView) listField.get(screen);
            onMain(() -> render.invoke(screen));
            waitForIdleSync();
            onMain(() -> queueList.setSelectionFromTop(7, 0));
            waitForIdleSync();
            java.util.concurrent.atomic.AtomicInteger first = new java.util.concurrent.atomic.AtomicInteger();
            onMain(() -> {
                first.set(queueList.getFirstVisiblePosition());
                require(first.get() > 0, "Synthetic list did not scroll");
                render.invoke(screen);
            });
            waitForIdleSync();
            onMain(() -> require(queueList.getFirstVisiblePosition() == first.get(),
                    "Refresh lost the first visible draft"));
            require(many.toString().equals(queue.getString("items", "")), "Refresh altered draft data");
            require(unexpected.get() == null, "Reload launched another activity");
        } finally {
            removeMonitor(outbound);
            if (activity != null) {
                Activity screen = activity;
                onMain(screen::finish);
            }
            require(queue.edit().remove("items").commit(), "Could not restore clean queue fixture");
        }
    }

    private String label(String name) {
        Context context = getTargetContext();
        return context.getString(context.getResources().getIdentifier(name, "string", context.getPackageName()));
    }

    private boolean awaitText(String text, boolean click) throws InterruptedException {
        for (int i = 0; i < 40; ++i) {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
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

    private static Button button(Activity activity, String name) throws ReflectiveOperationException {
        Field field = activity.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (Button) field.get(activity);
    }

    private interface Check { void run() throws Exception; }
    private void onMain(Check check) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> {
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
