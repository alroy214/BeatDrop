package com.alroy.beatdrop;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.Base64;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.json.JSONObject;

/** Installed, production-client TLS proof. The only test trust is scoped to this process. */
public final class ManagedQrProof extends Instrumentation {
    private Bundle args;
    private static final String ORIGIN = "https://localhost";
    private static final String CLIP = "content://media/external/video/media/999";
    private static final String LINK = "https://drive.google.com/file/d/ManagedQrSynthetic_1/view";

    @Override public void onCreate(Bundle input) {
        super.onCreate(input);
        args = input;
        if ("drive_reconnect_lifecycle".equals(args.getString("fixturePhase")))
            android.util.Log.i(DriveReconnectLifecycleProof.DIAGNOSTIC_TAG, "PHASE instrumentation-onCreate-before-start");
        start();
    }

    @Override public void onStart() {
        try {
            if ("drive_sync_store".equals(args.getString("fixturePhase"))) {
                DriveSyncQueueStoreProof.run(getTargetContext());
                result(Activity.RESULT_OK, "BEATDROP_DRIVE_SYNC_STORE_PASS");
                return;
            }
            if ("drive_sync_native".equals(args.getString("fixturePhase"))) {
                new DriveSyncNativeProof(this).run();
                result(Activity.RESULT_OK, "BEATDROP_DRIVE_SYNC_NATIVE_PASS");
                return;
            }
            if ("drive_reconnect_lifecycle".equals(args.getString("fixturePhase"))) {
                android.util.Log.i(DriveReconnectLifecycleProof.DIAGNOSTIC_TAG, "PHASE instrumentation-onStart");
                new DriveReconnectLifecycleProof(this).run();
                android.util.Log.i(DriveReconnectLifecycleProof.DIAGNOSTIC_TAG, "PHASE instrumentation-before-terminal");
                result(Activity.RESULT_OK, "BEATDROP_DRIVE_RECONNECT_LIFECYCLE_PASS");
                return;
            }
            if ("drive_recreate".equals(args.getString("fixturePhase"))) {
                new DriveProof(this).run(args.getString("fixture"));
                result(Activity.RESULT_OK, "BEATDROP_MANAGED_DRIVE_PROOF_PASS");
                return;
            }
            trustFixtureCertificate();
            switch (args.getString("fixturePhase", "")) {
                case "reserve_publish" -> {
                    exercise();
                    result(Activity.RESULT_OK, "MANAGED_QR_RESTART_PUBLISH_PENDING");
                }
                case "resume_publish" -> {
                    resumePublish();
                    result(Activity.RESULT_OK, "MANAGED_QR_RESTART_REVOKE_PENDING");
                }
                case "resume_revoke" -> {
                    resumeRevoke();
                    result(Activity.RESULT_OK, "MANAGED_QR_TLS_PROOF_OK");
                }
                default -> throw new IllegalArgumentException("Unknown fixture phase");
            }
        } catch (Throwable failure) {
            Bundle output = new Bundle();
            output.putString("stream", "\nMANAGED_QR_TLS_PROOF_FAILED: "
                    + android.util.Log.getStackTraceString(failure) + "\n");
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private void result(int result, String marker) {
        Bundle output = new Bundle();
        output.putString("stream", "\n" + marker + "\n");
        finish(result, output);
    }

    private void trustFixtureCertificate() throws Exception {
        byte[] der = Base64.getDecoder().decode(args.getString("fixtureCert"));
        var certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        KeyStore anchors = KeyStore.getInstance(KeyStore.getDefaultType());
        anchors.load(null, null);
        anchors.setCertificateEntry("fixture", certificate);
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(anchors);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
        // The standard HTTPS hostname verifier remains enabled.
    }

    private void exercise() throws Exception {
        ManagedQrSync manager = new ManagedQrSync(getTargetContext());
        DeliveryRequest.Item item = DeliveryRequest.capture(CLIP, DeliveryChannel.QR, null, 1L);
        String id = item.id();
        String key = args.getString("fixtureKey");
        var local = manager.create(id, ORIGIN, key);
        require(local.state() == ManagedQr.State.UNCONFIRMED, "Before reserve acknowledgment");
        hidden(local);
        expectIo(() -> manager.perform(id, ManagedQr.Action.RESERVE, "w".repeat(43)));
        require(manager.get(id).equals(local), "Unauthorized reservation changed state");
        var pending = manager.perform(id, ManagedQr.Action.RESERVE, key);
        require(pending.state() == ManagedQr.State.PENDING, "Reservation not pending");
        String publicUrl = pending.recipientUrl();
        require(publicUrl.equals(ORIGIN + "/v/" + pending.token()), "Wrong reserved URL");
        require(!publicUrl.contains(pending.owner()), "Owner capability in recipient URL");
        require(!guest(pending.token(), 200).getBoolean("ready"), "Recipient sees ready before publication");

        rejectLegacyPendingWithoutApproval(id, pending);
        var handoff = ManagedDriveHandoff.forward(item, pending.state(), CLIP, LINK);
        require(handoff.publish() && handoff.item().link().equals(LINK), "Drive fixture is not approved for this QR");
        manager.markPublish(id, handoff.item().link());
        expectIo(() -> manager.perform(id, ManagedQr.Action.PUBLISH, handoff.item().link()));
        var unconfirmed = new ManagedQrSync(getTargetContext()).get(id);
        require(unconfirmed.state() == ManagedQr.State.PUBLICATION_PENDING, "Lost acknowledgment shown as published");
        hidden(unconfirmed);
        require(LINK.equals(guest(pending.token(), 200).getString("link")), "Server did not commit before lost reply");
        require(fixtureState().edit().putString("delivery", id).putString("publicUrl", publicUrl).commit(),
                "Could not persist the synthetic fixture handle");
    }

    private void rejectLegacyPendingWithoutApproval(String id, ManagedQr.Entry pending) throws Exception {
        // Model only the old persisted shape; don't touch any provider or real fixture data.
        var prefs = getTargetContext().getSharedPreferences("managed_qr_v1", 0);
        String recordKey = "qr:" + id;
        String original = prefs.getString(recordKey, null);
        require(original != null, "Missing synthetic reserved QR");
        JSONObject legacy = new JSONObject(original).put("state", ManagedQr.State.PUBLICATION_PENDING.name());
        legacy.remove("approvedLink");
        require(prefs.edit().putString(recordKey, legacy.toString()).commit(), "Could not seed legacy pending state");
        try {
            var restarted = new ManagedQrSync(getTargetContext());
            require(restarted.get(id).state() == ManagedQr.State.PUBLICATION_PENDING, "Missing legacy pending state");
            try {
                restarted.resumeApproved(id, ManagedQr.Action.PUBLISH);
                throw new AssertionError("Legacy pending without approval was retried");
            } catch (IllegalStateException expected) {
                require("QR needs explicit link approval".equals(expected.getMessage()), "Unexpected legacy error");
            }
            require(!guest(pending.token(), 200).getBoolean("ready"), "Unapproved legacy QR is public");
        } finally {
            require(prefs.edit().putString(recordKey, original).commit(), "Could not restore fixture");
        }
    }

    private android.content.SharedPreferences fixtureState() {
        // Test harness only: persist the fixture selector, never the owner capability.
        return getTargetContext().getSharedPreferences("managed_qr_proof", 0);
    }

    private String persistedId() {
        String id = fixtureState().getString("delivery", "");
        require(!id.isEmpty(), "Missing fixture handle after process restart");
        return id;
    }

    private void resumePublish() throws Exception {
        String id = persistedId();
        var manager = new ManagedQrSync(getTargetContext());
        var before = manager.get(id);
        require(before != null && before.state() == ManagedQr.State.PUBLICATION_PENDING,
                "Publication state did not survive process restart");
        hidden(before);
        String differentLink = "https://drive.google.com/file/d/differentQrFixture456/view";
        try {
            manager.perform(id, ManagedQr.Action.PUBLISH, differentLink);
            throw new AssertionError("A different link was accepted after restart");
        } catch (IllegalStateException expected) {
            require(manager.get(id).state() == ManagedQr.State.PUBLICATION_PENDING,
                    "Rejecting a changed link altered the pending approval");
        }
        var ready = manager.resumeApproved(id, ManagedQr.Action.PUBLISH);
        require(ready.state() == ManagedQr.State.READY
                && ready.recipientUrl().equals(fixtureState().getString("publicUrl", "")),
                "Retry changed the URL or did not acknowledge publication");
        manager.markRevoke(id);
        expectIo(() -> manager.perform(id, ManagedQr.Action.REVOKE, ""));
        var revoking = new ManagedQrSync(getTargetContext()).get(id);
        require(revoking.state() == ManagedQr.State.REVOCATION_PENDING, "Failed readback shown as revoked");
        hidden(revoking);
        require(!guest(ready.token(), 404).has("link"), "Revoked guest still sees provider link");
    }

    private void resumeRevoke() throws Exception {
        String id = persistedId();
        var manager = new ManagedQrSync(getTargetContext());
        var before = manager.get(id);
        require(before != null && before.state() == ManagedQr.State.REVOCATION_PENDING,
                "Revocation state did not survive process restart");
        hidden(before);
        var revoked = manager.resumeApproved(id, ManagedQr.Action.REVOKE);
        require(!guest(revoked.token(), 404).has("link"), "Retry exposed the revoked provider link");
        require(revoked.state() == ManagedQr.State.REVOKED, "Revocation readback did not complete");
        hidden(revoked);
    }

    private static JSONObject guest(String token, int expectedStatus) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(ORIGIN + "/api/public/" + token)
                .openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        try {
            require(connection.getResponseCode() == expectedStatus, "Unexpected guest status");
            require("no-store".equals(connection.getHeaderField("Cache-Control")), "Cacheable guest status");
            try (var body = expectedStatus >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                return new JSONObject(new String(body.readAllBytes(), StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }

    private static void hidden(ManagedQr.Entry entry) {
        try { entry.recipientUrl(); throw new AssertionError("Unconfirmed URL exposed"); }
        catch (IllegalStateException expected) { }
    }

    private static void expectIo(IoAction action) throws Exception {
        try { action.run(); throw new AssertionError("Expected unconfirmed server call"); }
        catch (IOException expected) { }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private interface IoAction { void run() throws Exception; }
}
