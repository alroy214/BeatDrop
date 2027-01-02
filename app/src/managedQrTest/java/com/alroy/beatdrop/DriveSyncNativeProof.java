package com.alroy.beatdrop;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Disposable emulator only. No Google token/account/API, QR, real media or gallery.
 * Exercises the actual native stage/journal adapter and Activity lifecycle. */
final class DriveSyncNativeProof {
    private static final String EMAIL = "native-drive-fixture@example.invalid";
    private static final String VIDEO = "content://media/external/video/media/190023487112410";
    private static final String FILE_ID = "NativeDriveFixtureId";
    private static final String QUEUE_ALIAS = "beatdrop.drive.sync-queue.v1";
    private final Instrumentation device;

    DriveSyncNativeProof(Instrumentation device) { this.device = device; }

    void run() throws Exception {
        Context context = device.getTargetContext();
        require("com.alroy.beatdrop.managedqr".equals(context.getPackageName()), "Disposable proof package required");
        File dir = context.getNoBackupFilesDir();
        File queueFile = new File(dir, "drive-sync-state-v1");
        File stage = new File(dir, "drive-video-" + DriveUploadJournal.hash(VIDEO));
        File journal = new File(dir, "drive-upload-" + DriveUploadJournal.hash(VIDEO));
        List<File> fixtures = List.of(queueFile, new File(queueFile + ".bak"), new File(queueFile + ".new"),
                stage, new File(stage + ".tmp"), journal, new File(journal + ".bak"), new File(journal + ".new"));
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        require(!keys.containsAlias(QUEUE_ALIAS) && fixtures.stream().noneMatch(File::exists),
                "Existing state is not a disposable fixture");
        try {
            byte[] selectedBytes = new byte[512 * 1024 + 31];
            for (int i=0; i<selectedBytes.length; i++) selectedBytes[i] = (byte)(i*17+i/65536);
            Files.write(stage.toPath(), selectedBytes);
            require(stage.setReadOnly(), "Could not make exact test stage immutable");
            String digest = DriveUploadJournal.hex(java.security.MessageDigest.getInstance("SHA-256").digest(selectedBytes));
            var selected = new DriveSyncQueue.Selection(VIDEO, "Native synthetic clip", digest,
                    selectedBytes.length, "video/mp4");
            var queue = DriveSyncNativeRunner.queue(context);
            var fake = new FakeDrive();
            var session = queue.connect(queue.beginAccountSelection(), EMAIL, fake);
            DriveSyncNativeRunner.admit(context, queue, session, selected);

            // Actual Activity entrypoints: old synchronous legacy proof cannot bypass
            // an admitted URI, and local discard cannot delete or replace its stage.
            var legacy = DriveDeliveryActivity.class.getDeclaredMethod("uploadOne", Context.class,
                    String.class, String.class, DriveVideoUpload.Transport.class,
                    DriveDeliveryActivity.LinkState.class, String.class);
            legacy.setAccessible(true);
            var discard = DriveDeliveryActivity.class.getDeclaredMethod("removeLocalStage", Context.class, String.class);
            discard.setAccessible(true);
            var legacyState = new DriveDeliveryActivity.LinkState();
            int before = fake.abouts.get();
            try { expectDenied(() -> legacy.invoke(null, context, VIDEO, selected.label(), fake, legacyState, EMAIL)); }
            finally { legacyState.onCleared(); }
            require(fake.abouts.get() == before && !Boolean.TRUE.equals(discard.invoke(null, context, VIDEO))
                    && stage.isFile(), "Legacy route escaped ownership or deleted selected stage");

            // Native runner, encrypted journal and real production private methods.
            var first = DriveSyncNativeRunner.capture(context, DriveSyncQueue.manualTap(VIDEO, true));
            expectDenied(() -> DriveSyncNativeRunner.retry(context, first.queue(), first.queue().lookupOwned(VIDEO),
                    EMAIL, fake, first.attempt()));
            require(fake.creates.get() == 1 && fake.generates.get() == 1 && journal.isFile(),
                    "Ambiguous create did not preserve one journal reservation");
            var reopened = DriveSyncNativeRunner.queue(context);
            var saved = reopened.lookupOwned(VIDEO);
            require(saved.createAttempted() && FILE_ID.equals(saved.reservedId())
                    && saved.phase() == DriveSyncQueue.Phase.REVIEW, "Native durable create intent lost");
            var second = DriveSyncNativeRunner.capture(context, DriveSyncQueue.manualTap(VIDEO, true));
            expectDenied(() -> DriveSyncNativeRunner.retry(context, second.queue(), second.queue().lookupOwned(VIDEO),
                    EMAIL, fake, second.attempt()));
            require(fake.creates.get() == 1 && fake.generates.get() == 1, "Explicit retry repeated ambiguous POST");

            require(journal.delete(), "Could not simulate loss of synthetic journal");
            var lost = DriveSyncNativeRunner.capture(context, DriveSyncQueue.manualTap(VIDEO, true));
            expectDenied(() -> DriveSyncNativeRunner.retry(context, lost.queue(), lost.queue().lookupOwned(VIDEO),
                    EMAIL, fake, lost.attempt()));
            require(fake.creates.get() == 1 && fake.generates.get() == 1 && !journal.exists()
                    && !Boolean.TRUE.equals(discard.invoke(null, context, VIDEO))
                    && java.util.Arrays.equals(selectedBytes, Files.readAllBytes(stage.toPath())),
                    "Lost journal or manual cleanup recreated remote intent or deleted stage");

            // Delayed native retry cannot obtain a fresh epoch after same-account reconnect.
            var stale = DriveSyncNativeRunner.capture(context, DriveSyncQueue.manualTap(VIDEO, true));
            try (var stop = DriveSyncQueue.disconnectTap()) {
                require(stop != null, "Missing stop fence");
                reopened.disconnectOwned(VIDEO);
            }
            reopened.connect(reopened.beginAccountSelection(), EMAIL, fake);
            var otherToken = new FakeDrive();
            expectDenied(() -> DriveSyncNativeRunner.retry(context, stale.queue(), stale.queue().lookupOwned(VIDEO),
                    EMAIL, otherToken, stale.attempt()));
            require(otherToken.abouts.get() == 0 && otherToken.creates.get() == 0,
                    "Stale native callback contacted a new token transport");

            verifyMainTapRotation(context, reopened, fake);
            require(fake.creates.get() == 1 && fake.generates.get() == 1 && fake.mutationsOtherThanCreate.get() == 0,
                    "Unexpected provider mutation in native fixture");
        } finally {
            for (File fixture : fixtures) {
                if (fixture.exists() && !fixture.delete()) throw new IOException("Could not remove synthetic fixture");
            }
            keys.deleteEntry(QUEUE_ALIAS);
        }
    }

    private void verifyMainTapRotation(Context context, DriveSyncQueue queue, FakeDrive fake) throws Exception {
        Intent intent = new Intent()
                .putExtra("video", VIDEO).putExtra("label", "Native synthetic clip")
                ;
        Activity original = device.startActivitySync(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); onMain(() -> DrivePopup.show((androidx.appcompat.app.AppCompatActivity) original, intent, bundle -> {})); device.waitForIdleSync();
        device.waitForIdleSync();
        Application app = original.getApplication();
        AtomicReference<Activity> recreated = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        CountDownLatch gateEntered = new CountDownLatch(1);
        CountDownLatch releaseGate = new CountDownLatch(1);
        CountDownLatch tapFinished = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger externalLaunches = new AtomicInteger();
        var pending = queue.beginAccountSelection();
        Thread heldProvider = new Thread(() -> {
            try {
                queue.reconnect(pending, (method, uri, headers, body) -> {
                    gateEntered.countDown();
                    try {
                        if (!releaseGate.await(20, TimeUnit.SECONDS)) throw new IOException("Fixture gate timeout");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt(); throw new IOException(e);
                    }
                    return fake.exchange(method, uri, headers, body);
                });
            } catch (Throwable problem) { failure.set(problem); }
        }, "native-drive-fixture-gate");
        var observer = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                if (a != original && a instanceof MainActivity) { recreated.set(a); resumed.countDown(); }
            }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        };
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent launch) {
                if (launch.getComponent() != null && context.getPackageName().equals(launch.getComponent().getPackageName()))
                    return null;
                externalLaunches.incrementAndGet();
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        device.addMonitor(monitor);
        onMain(() -> app.registerActivityLifecycleCallbacks(observer));
        heldProvider.start();
        Thread ui = new Thread(() -> {
            try {
                onMain(() -> {
                    require(button(popup(original), "upload").performClick(), "Actual upload tap did not dispatch");
                    require(!button(popup(original), "upload").isEnabled() && !button(popup(original), "disconnect").isEnabled()
                            && !button(popup(original), "discard").isEnabled(), "Busy controls deceptively enabled");
                    require(state(popup(original)).pendingTap != null, "No original UI tap snapshot");
                    original.recreate();
                });
            } catch (Throwable problem) { failure.set(problem); }
            finally { tapFinished.countDown(); }
        }, "native-drive-fixture-ui");
        try {
            require(gateEntered.await(8, TimeUnit.SECONDS), "Provider gate was not held");
            ui.start();
            require(tapFinished.await(5, TimeUnit.SECONDS) && releaseGate.getCount() == 1,
                    "Actual main tap blocked on provider gate");
            require(resumed.await(12, TimeUnit.SECONDS), "Activity could not rotate while durable capture waited");
            releaseGate.countDown();
            heldProvider.join(8000);
            ui.join(8000);
            require(!heldProvider.isAlive() && !ui.isAlive() && failure.get() == null, "Native worker/rotation failed");
            // Wait for the original capture worker to leave the executor, not a timing sleep.
            Activity replacement = recreated.get();
            var drained = new CountDownLatch(1);
            onMain(() -> state(popup(replacement)).privateUploadIo.execute(drained::countDown));
            require(drained.await(8, TimeUnit.SECONDS), "Old capture did not finish");
            device.waitForIdleSync();
            onMain(() -> {
                require(state(popup(replacement)).pendingTap == null && state(popup(replacement)).manualAction == null
                        && state(popup(replacement)).pendingLauncherAction == null, "Rotation revived old affirmative tap");
                require(button(popup(replacement), "upload").isEnabled() && button(popup(replacement), "disconnect").isEnabled(),
                        "Replacement controls did not recover");
            });
            require(externalLaunches.get() == 0, "Canceled native fixture launched real authorization");
        } finally {
            releaseGate.countDown();
            heldProvider.join(8000);
            if (ui.isAlive()) ui.join(8000);
            device.removeMonitor(monitor);
            onMain(() -> {
                app.unregisterActivityLifecycleCallbacks(observer);
                Activity replacement = recreated.get();
                if (replacement != null) replacement.finish();
                else if (!original.isDestroyed()) original.finish();
            });
            device.waitForIdleSync();
        }
    }

    private static final class FakeDrive implements DriveVideoUpload.Transport {
        final AtomicInteger abouts = new AtomicInteger();
        final AtomicInteger generates = new AtomicInteger();
        final AtomicInteger creates = new AtomicInteger();
        final AtomicInteger mutationsOtherThanCreate = new AtomicInteger();
        @Override public DriveVideoUpload.Response exchange(String method, java.net.URI uri,
                java.util.Map<String,String> headers, byte[] body) throws IOException {
            String path = uri.getPath();
            if ("GET".equals(method) && "/drive/v3/about".equals(path)) {
                abouts.incrementAndGet();
                return new DriveVideoUpload.Response(200, null, null, null, null, null, "native-fixture-owner",
                        null, null, false, EMAIL, null, false, null);
            }
            if ("GET".equals(method) && path.endsWith("/generateIds")) {
                generates.incrementAndGet();
                return new DriveVideoUpload.Response(200, null, null, null, null, FILE_ID, null, null, null,
                        false, null, null, false, null);
            }
            if ("GET".equals(method) && path.equals("/drive/v3/files/" + FILE_ID))
                return new DriveVideoUpload.Response(404, null, null, null);
            if ("POST".equals(method) && path.equals("/upload/drive/v3/files")) {
                creates.incrementAndGet();
                throw new IOException("Synthetic ambiguous create");
            }
            mutationsOtherThanCreate.incrementAndGet();
            throw new AssertionError("Unexpected synthetic provider action");
        }
    }

    @FunctionalInterface private interface Check { void run() throws Exception; }
    private void onMain(Check check) {
        AtomicReference<Throwable> problem = new AtomicReference<>();
        device.runOnMainSync(() -> { try { check.run(); } catch (Throwable failure) { problem.set(failure); } });
        if (problem.get() != null) throw new AssertionError(problem.get());
    }
    private static Object popup(Activity a) { return ((androidx.fragment.app.FragmentActivity) a).getSupportFragmentManager().getFragments().stream().filter(f -> f instanceof DriveDeliveryActivity).findFirst().orElseThrow(); } } private static DriveDeliveryActivity.LinkState state(Object activity) throws Exception {
        } private static DriveDeliveryActivity.LinkState state(Object activity) throws Exception { Field field = activity.getClass().getDeclaredField("linkState");
        field.setAccessible(true);
        return (DriveDeliveryActivity.LinkState) field.get(activity);
    }
    private static Button button(Object activity, String name) throws Exception {
        Field field = activity.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (Button) field.get(activity);
    }
    private static void expectDenied(Check action) throws Exception {
        try { action.run(); }
        catch (IOException expected) { return; }
        catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof IOException) return;
            throw failure;
        }
        throw new AssertionError("Expected fail-closed native action");
    }
    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
