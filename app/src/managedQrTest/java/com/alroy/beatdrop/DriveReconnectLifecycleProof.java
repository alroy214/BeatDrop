package com.alroy.beatdrop;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultRegistry;
import androidx.activity.result.contract.ActivityResultContract;
import androidx.core.app.ActivityOptionsCompat;
import androidx.lifecycle.Lifecycle;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Disposable managed-QR instrumentation only. The actual Activity/lifecycle, native queue
 * and reconnect helper run. Registry launches and Google authorization/identity are synthetic. */
final class DriveReconnectLifecycleProof {
    private static final String EMAIL = "reconnect-native@example.invalid";
    private static final String VIDEO = "content://media/external/video/media/190023487112499";
    private static final String OWNER = "ReconnectFixtureOwner";
    private static final String QUEUE_ALIAS = "beatdrop.drive.sync-queue.v1";
    private static final byte[] DATA = {12, 34, 56, 78};
    private final Instrumentation device;
    private Context context;
    private DriveSyncQueue.Job paused;

    DriveReconnectLifecycleProof(Instrumentation device) { this.device = device; }

    void run() throws Exception {
        context = device.getTargetContext();
        require("com.alroy.beatdrop.managedqr".equals(context.getPackageName()), "Disposable proof package required");
        require(android.os.Build.VERSION.SDK_INT >= 29, "Actual post-pause lifecycle fixture requires API 29+");
        File dir = context.getNoBackupFilesDir();
        File queueFile = new File(dir, "drive-sync-state-v1");
        File stage = new File(dir, "drive-video-" + DriveUploadJournal.hash(VIDEO));
        File journal = new File(dir, "drive-upload-" + DriveUploadJournal.hash(VIDEO));
        List<File> fixtures = List.of(queueFile, new File(queueFile + ".bak"), new File(queueFile + ".new"),
                stage, new File(stage + ".tmp"), journal, new File(journal + ".bak"), new File(journal + ".new"));
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
        require(!keys.containsAlias(QUEUE_ALIAS) && fixtures.stream().noneMatch(File::exists),
                "Existing account or files are not disposable fixture state");
        try {
            String hash = DriveUploadJournal.hex(java.security.MessageDigest.getInstance("SHA-256").digest(DATA));
            var selected = new DriveSyncQueue.Selection(VIDEO, "Reconnect synthetic", hash, DATA.length, "video/mp4");
            var q = DriveSyncNativeRunner.queue(context);
            var initial = new IdentityOnly(OWNER);
            var fresh = new DriveSyncQueue.FreshSelection(UUID.randomUUID(), selected);
            var attempt = q.captureSelected(DriveSyncQueue.confirmSelected(fresh));
            var privateSession = q.reserveSelected(attempt, EMAIL, initial, (exact, recovered) -> {});
            q.materializeSelected(privateSession, new ByteArrayInputStream(DATA));
            disconnect();
            paused = q.lookupOwned(VIDEO);
            require(paused.phase() == DriveSyncQueue.Phase.PAUSED && paused.ongoingConsent() != null,
                    "Synthetic selected recovery was not durably paused");
            verifyExternalResultsDeferredOnce();
            disconnect();
            verifyWrongOwner();
            verifyCaptureCanceled();
            verifyAuthorizationCanceled();
            verifyInFlightIdentityCanceled();
            verifyRotationRetiresCallback();
            verifyNoRun();
            require(fixtures.subList(3, fixtures.size()).stream().noneMatch(File::exists),
                    "Reconnect created a stage or upload journal");
        } finally {
            for (File file : fixtures) if (file.exists() && !file.delete())
                throw new IOException("Could not remove synthetic fixture file");
            keys.deleteEntry(QUEUE_ALIAS);
        }
    }

    private void disconnect() throws IOException {
        try (var fence = DriveSyncQueue.disconnectTap()) {
            DriveSyncNativeRunner.queue(context).disconnectOwned(VIDEO);
        }
    }

    private void verifyNoRun() throws IOException {
        var q = DriveSyncNativeRunner.queue(context);
        require(paused.equals(q.lookupOwned(VIDEO)), "Reconnect mutated phase, reservation or consent");
        var edge = new DriveSelectedOpportunity().opened(VIDEO, true);
        try { q.capturePending(edge); throw new AssertionError("Reconnect rearmed paused recovery"); }
        catch (IOException expected) { /* Correctly retained explicit paused state. */ }
    }

    private static final class IdentityOnly implements DriveVideoUpload.Transport {
        final AtomicInteger reads = new AtomicInteger();
        final String owner;
        CountDownLatch entered, release;
        IdentityOnly(String owner) { this.owner = owner; }
        public DriveVideoUpload.Response exchange(String method, java.net.URI uri,
                Map<String,String> headers, byte[] body) throws IOException {
            require("GET".equals(method) && "/drive/v3/about".equals(uri.getPath()) && body.length == 0,
                    "Reconnect escaped identity-only provider scope");
            reads.incrementAndGet();
            if (entered != null) {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("Synthetic identity timeout");
                } catch (InterruptedException canceled) { Thread.currentThread().interrupt(); throw new IOException(canceled); }
            }
            return new DriveVideoUpload.Response(200,null,null,null,null,null,owner,null,null,false,EMAIL,null,false,null);
        }
    }

    private static final class Registry extends ActivityResultRegistry {
        int pickerCode, resolutionCode, pickerLaunches, resolutionLaunches;
        @Override public <I,O> void onLaunch(int code, ActivityResultContract<I,O> contract, I input,
                ActivityOptionsCompat options) {
            if (contract instanceof androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult) {
                pickerCode = code; pickerLaunches++;
            } else if (contract instanceof androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult) {
                resolutionCode = code; resolutionLaunches++;
            } else throw new AssertionError("Unexpected external launch");
        }
        void pickerResult() {
            require(dispatchResult(pickerCode, Activity.RESULT_OK, new Intent()
                    .putExtra(AccountManager.KEY_ACCOUNT_NAME, EMAIL)
                    .putExtra(AccountManager.KEY_ACCOUNT_TYPE, "com.google")), "Picker result not correlated");
        }
        void resolutionResult() {
            require(dispatchResult(resolutionCode, Activity.RESULT_OK, new Intent()), "Resolution result not correlated");
        }
    }

    private final class Authorization implements DriveReconnectOnlyUi.AuthorizationPort {
        int requests, decodes, tokenReads;
        Consumer<DriveReconnectOnlyUi.Grant> callback;
        final IdentityOnly identity;
        Authorization(String owner) { identity = new IdentityOnly(owner); }
        public void authorize(Account account, Consumer<DriveReconnectOnlyUi.Grant> success,
                Runnable failed, Runnable canceled) {
            require(EMAIL.equals(account.name) && "com.google".equals(account.type), "Wrong picked account");
            requests++; callback = success;
        }
        DriveReconnectOnlyUi.Grant grant(boolean resolution) {
            return new DriveReconnectOnlyUi.Grant() {
                public boolean hasResolution() { return resolution; }
                public PendingIntent resolution() {
                    return PendingIntent.getActivity(context, 12391, new Intent(context, DriveDeliveryActivity.class),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                }
                public List<String> scopes() { return List.of(DriveVideoUpload.SCOPE); }
                public String token() { tokenReads++; return "synthetic-no-provider-token"; }
            };
        }
        void deliver(boolean resolution) {
            require(callback != null, "No authorization callback");
            Consumer<DriveReconnectOnlyUi.Grant> once = callback;
            callback = null; once.accept(grant(resolution));
        }
        public DriveReconnectOnlyUi.Grant decode(Intent data) { decodes++; return grant(false); }
        public DriveVideoUpload.Transport transport(String token) {
            require("synthetic-no-provider-token".equals(token), "Unexpected token");
            return identity;
        }
    }

    private record Screen(DriveDeliveryActivity activity, DriveReconnectOnlyUi ui, Registry registry,
                          Authorization auth, ExecutorService io) {}

    private Screen open(String owner) throws Exception {
        DriveDeliveryActivity activity = (DriveDeliveryActivity) device.startActivitySync(new Intent(context, DriveDeliveryActivity.class)
                .putExtra("video", VIDEO).putExtra("label", "Reconnect synthetic").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        device.waitForIdleSync();
        var registry = new Registry(); var auth = new Authorization(owner);
        AtomicReference<Screen> result = new AtomicReference<>();
        main(() -> {
            var original = (DriveReconnectOnlyUi) field(activity, "reconnectUi");
            var panel = (LinearLayout)((TextView)field(original,"detail")).getParent();
            var io = (ExecutorService)field(original,"io");
            var allowed = (BooleanSupplier)field(original,"allowed");
            var started = (Runnable)field(original,"started");
            var finished = (IntConsumer)field(original,"finished");
            var changed = (Runnable)field(original,"changed");
            original.close(); panel.removeAllViews();
            var replacement = new DriveReconnectOnlyUi(activity, VIDEO, panel, io, allowed, started,
                    finished, changed, registry, auth);
            setField(activity, "reconnectUi", replacement);
            replacement.refresh();
            result.set(new Screen(activity,replacement,registry,auth,io));
        });
        await(() -> enabled(result.get()), "Actual reconnect-only button not available");
        return result.get();
    }

    private boolean enabled(Screen screen) throws Exception {
        var b=(Button)field(screen.ui(),"button");
        return b.isShown() && b.isEnabled();
    }

    private void click(Screen screen) throws Exception {
        main(() -> {
            require(enabled(screen), "Reconnect-only button not enabled");
            require(((Button)field(screen.ui(),"button")).performClick(), "Reconnect click failed");
        });
    }
    private void startPicker(Screen screen) throws Exception {
        click(screen);
        await(() -> screen.registry().pickerLaunches == 1, "Picker was not launched once");
    }
    /** A real second, inert DriveDeliveryActivity covers the original. No direct
     * lifecycle-method simulation or real picker/provider is used. */
    private Activity cover(Screen screen, Action atStarted) throws Exception {
        var app = screen.activity().getApplication();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger paused = new AtomicInteger();
        var observer = new Application.ActivityLifecycleCallbacks() {
            public void onActivityPostPaused(Activity a) {
                if (a != screen.activity()) return;
                paused.incrementAndGet();
                try {
                    require(screen.activity().getLifecycle().getCurrentState() == Lifecycle.State.STARTED,
                            "Actual post-pause lifecycle did not reach STARTED");
                    if (atStarted != null) atStarted.run();
                } catch (Throwable problem) { failure.set(problem); }
            }
            public void onActivityResumed(Activity a) {}
            public void onActivityCreated(Activity a,Bundle b) {}
            public void onActivityStarted(Activity a) {}
            public void onActivityPaused(Activity a) {}
            public void onActivityStopped(Activity a) {}
            public void onActivitySaveInstanceState(Activity a,Bundle b) {}
            public void onActivityDestroyed(Activity a) {}
        };
        app.registerActivityLifecycleCallbacks(observer);
        Activity overlay = null;
        try {
            overlay = device.startActivitySync(new Intent(context, DriveDeliveryActivity.class)
                    .putExtra("video","content://media/external/video/media/190023487112500")
                    .putExtra("label","Inert lifecycle cover").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            require(overlay != screen.activity(), "Fixture cover did not create a second Activity");
            await(() -> screen.activity().getLifecycle().getCurrentState() == Lifecycle.State.CREATED,
                    "Actual covered lifecycle did not reach STOPPED");
            require(paused.get() == 1 && failure.get() == null, "Actual STARTED callback failed");
            return overlay;
        } catch (Throwable problem) {
            if (overlay != null) { Activity failed=overlay; main(failed::finish); }
            throw new AssertionError("Actual lifecycle cover failed",problem);
        } finally { app.unregisterActivityLifecycleCallbacks(observer); }
    }
    private void uncover(Screen screen, Activity overlay) throws Exception {
        main(overlay::finish);
        await(() -> screen.activity().getLifecycle().getCurrentState() == Lifecycle.State.RESUMED,
                "Actual lifecycle did not resume after cover");
    }
    private void close(Screen screen) throws Exception {
        main(screen.activity()::finish); device.waitForIdleSync();
        require(screen.io().awaitTermination(10,TimeUnit.SECONDS), "Fixture worker did not terminate");
    }

    private void verifyExternalResultsDeferredOnce() throws Exception {
        Screen screen = open(OWNER);
        try {
            startPicker(screen);
            Activity pickerCover = cover(screen, screen.registry()::pickerResult);
            try { require(screen.auth().requests == 0, "Picker authorized before RESUMED"); }
            finally { uncover(screen,pickerCover); }
            require(screen.auth().requests == 1, "Picker result was not delivered exactly once");
            main(() -> screen.auth().deliver(true));
            require(screen.registry().resolutionLaunches == 1, "Consent was not launched once");
            Activity consentCover = cover(screen,null);
            try {
                main(screen.registry()::resolutionResult);
                require(screen.auth().decodes == 0 && screen.auth().tokenReads == 0, "Stopped consent extracted a token");
            } finally { uncover(screen,consentCover); }
            await(() -> !screen.ui().active(), "Connection-only action did not settle");
            require(screen.auth().decodes == 1 && screen.auth().tokenReads == 1
                    && screen.auth().identity.reads.get() == 1, "Deferred result did not perform exactly one identity proof");
            require(DriveSyncNativeRunner.queue(context).rememberedAccount() != null, "Durable same-owner connection missing");
            require(screen.registry().pickerLaunches == 1 && screen.registry().resolutionLaunches == 1,
                    "Resume repeated an external launch");
            noTransfer(screen);
            verifyNoRun();
        } finally { close(screen); }
    }

    private void verifyWrongOwner() throws Exception {
        Screen screen = open("WrongFixtureOwner");
        try {
            startPicker(screen);
            main(screen.registry()::pickerResult);
            main(() -> screen.auth().deliver(false));
            await(() -> !screen.ui().active(), "Wrong-owner callback did not settle");
            require(screen.auth().identity.reads.get() == 1
                    && DriveSyncNativeRunner.queue(context).rememberedAccount() == null,
                    "Wrong owner was admitted");
            noTransfer(screen); verifyNoRun();
        } finally { close(screen); }
    }

    private void verifyCaptureCanceled() throws Exception {
        Screen screen = open(OWNER);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            screen.io().execute(() -> {
                entered.countDown();
                try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            require(entered.await(5,TimeUnit.SECONDS), "Capture fixture worker not held");
            click(screen);
            Activity overlay = cover(screen,null);
            try { release.countDown(); } finally { uncover(screen,overlay); }
            await(() -> enabled(screen), "Canceled capture did not settle");
            require(screen.registry().pickerLaunches == 0 && screen.auth().requests == 0,
                    "Paused capture reached external launch");
            noTransfer(screen); verifyNoRun();
        } finally { release.countDown(); close(screen); }
    }

    private void verifyAuthorizationCanceled() throws Exception {
        Screen screen = open(OWNER);
        try {
            startPicker(screen); main(screen.registry()::pickerResult);
            require(screen.auth().requests == 1, "Authorization callback not pending");
            Activity overlay = cover(screen,null);
            try { main(() -> screen.auth().deliver(true)); } finally { uncover(screen,overlay); }
            await(() -> enabled(screen), "Canceled authorization stuck busy");
            require(screen.registry().resolutionLaunches == 0 && screen.auth().identity.reads.get() == 0,
                    "Paused authorization launched resolution or identity proof");
            noTransfer(screen); verifyNoRun();
        } finally { close(screen); }
    }

    private void verifyInFlightIdentityCanceled() throws Exception {
        Screen screen = open(OWNER);
        var identity = screen.auth().identity;
        identity.entered = new CountDownLatch(1); identity.release = new CountDownLatch(1);
        try {
            startPicker(screen); main(screen.registry()::pickerResult); main(() -> screen.auth().deliver(false));
            require(identity.entered.await(5,TimeUnit.SECONDS), "Synthetic identity request not admitted");
            Activity overlay = cover(screen,null);
            try { identity.release.countDown(); } finally { uncover(screen,overlay); }
            await(() -> enabled(screen), "Canceled identity did not settle");
            require(identity.reads.get() == 1 && DriveSyncNativeRunner.queue(context).rememberedAccount() == null,
                    "Paused identity callback committed connection");
            noTransfer(screen); verifyNoRun();
        } finally { identity.release.countDown(); close(screen); }
    }

    private void verifyRotationRetiresCallback() throws Exception {
        Screen screen = open(OWNER);
        Application app = screen.activity().getApplication();
        AtomicReference<Activity> replacement = new AtomicReference<>();
        CountDownLatch resumed = new CountDownLatch(1);
        var observer = new Application.ActivityLifecycleCallbacks() {
            public void onActivityResumed(Activity a) {
                if (a != screen.activity() && a instanceof DriveDeliveryActivity) { replacement.set(a); resumed.countDown(); }
            }
            public void onActivityCreated(Activity a,Bundle b) {}
            public void onActivityStarted(Activity a) {}
            public void onActivityPaused(Activity a) {}
            public void onActivityStopped(Activity a) {}
            public void onActivitySaveInstanceState(Activity a,Bundle b) {}
            public void onActivityDestroyed(Activity a) {}
        };
        app.registerActivityLifecycleCallbacks(observer);
        try {
            startPicker(screen);
            main(screen.activity()::recreate);
            require(resumed.await(10,TimeUnit.SECONDS), "Recreated Activity not resumed");
            main(() -> screen.registry().dispatchResult(screen.registry().pickerCode, Activity.RESULT_OK,
                    new Intent().putExtra(AccountManager.KEY_ACCOUNT_NAME,EMAIL)
                            .putExtra(AccountManager.KEY_ACCOUNT_TYPE,"com.google")));
            require(screen.auth().requests == 0 && screen.auth().identity.reads.get() == 0,
                    "Destroyed Activity's callback escaped");
            require(DriveSyncNativeRunner.queue(context).rememberedAccount() == null, "Rotation changed durable connection");
            verifyNoRun();
        } finally {
            app.unregisterActivityLifecycleCallbacks(observer);
            Activity next=replacement.get();
            if (next!=null) {
                main(next::finish); device.waitForIdleSync();
                require(screen.io().awaitTermination(10,TimeUnit.SECONDS), "Rotated fixture worker did not terminate");
            } else close(screen);
        }
    }

    private void noTransfer(Screen screen) throws Exception {
        main(() -> {
            var link = (DriveDeliveryActivity.LinkState)field(screen.activity(),"linkState");
            require(link.uploadToken == null && link.uploadSession == null && link.admittedShareBinding == null
                    && link.uploadUi.getValue() == null && link.linkUi.getValue() == null
                    && link.privateReceipt.forVideo(VIDEO) == null
                    && field(screen.activity(),"accessToken") == null && field(screen.activity(),"fileId") == null,
                    "Connection-only Activity invoked upload or sharing");
        });
    }
    private static Object field(Object target,String name) throws Exception {
        Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private static void setField(Object target,String name,Object value) throws Exception {
        Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
    }
    @FunctionalInterface interface Action { void run() throws Exception; }
    @FunctionalInterface interface Condition { boolean get() throws Exception; }
    private void main(Action action) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        device.runOnMainSync(() -> {try{action.run();}catch(Throwable t){failure.set(t);}});
        if (failure.get()!=null) throw new AssertionError("Fixture main action failed",failure.get());
    }
    private void await(Condition condition,String message) throws Exception {
        long end=android.os.SystemClock.uptimeMillis()+10000;
        while(android.os.SystemClock.uptimeMillis()<end){
            AtomicReference<Boolean> value=new AtomicReference<>(false);
            main(()->value.set(condition.get()));
            if(value.get())return;
            Thread.sleep(25);
        }
        throw new AssertionError(message);
    }
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
}
