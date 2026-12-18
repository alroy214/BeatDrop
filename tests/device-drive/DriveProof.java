package com.alroy.beatdrop.driveproof;

import android.app.Activity;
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
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Disposable emulator only. No Google account, request or real media. */
public final class DriveProof extends Instrumentation {
    private static final String ACTIVITY = "com.alroy.beatdrop.DriveDeliveryActivity";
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
            verifyCancelledAuthorizationAfterRecreation(intent);
            verifyPrivateReceiptAfterRecreation(intent);
            result.putString("stream", "\nBEATDROP_MANAGED_DRIVE_PROOF_PASS\n");
        } catch (Throwable error) {
            result.putString("stream", "\nBEATDROP_MANAGED_DRIVE_PROOF_FAILED: " + error + "\n");
        } finally {
            if (video != null) getTargetContext().getContentResolver().delete(video, null, null);
        }
        finish(result.getString("stream", "").contains("BEATDROP_MANAGED_DRIVE_PROOF_PASS")
                ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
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
                replacement.finish();
            });
        } finally {
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
        waitForIdleSync();
    }

    private void verifyPrivateReceiptAfterRecreation(Intent intent) throws Exception {
        Activity first = startActivitySync(intent);
        waitForIdleSync();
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
            onMain(() -> {
                require(!button(replacement, "upload").isEnabled(), "Recreated screen offered duplicate upload");
                require(button(replacement, "share").isEnabled(), "Private receipt was lost");
                require(label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                        "Private upload was incorrectly shown as shared");
                require(button(replacement, "share").performClick(), "Could not open link consent");
            });
            require(awaitText(label("drive_anyone_confirmation"), false), "Link consent not rendered");
            require(awaitText(getTargetContext().getString(android.R.string.cancel), true), "Link consent not cancellable");
            waitForIdleSync();
            onMain(() -> {
                require(!button(replacement, "upload").isEnabled(), "Cancellation enabled duplicate upload");
                require(button(replacement, "share").isEnabled(), "Cancellation discarded private receipt");
                require(label("drive_create_link").contentEquals(button(replacement, "share").getText()),
                        "Cancellation made the link appear shared");
                replacement.finish();
            });
        } finally {
            onMain(() -> app.unregisterActivityLifecycleCallbacks(observer));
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

