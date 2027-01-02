package com.alroy.beatdrop;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import javax.crypto.KeyAgreement;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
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
            scanRegisterAndPull(manager, id, pending);
        require(fixtureState().edit().putString("delivery", id).putString("publicUrl", publicUrl).commit(),
                "Could not persist the synthetic fixture handle");
    }


    // Emulator equivalent of a physical scan: encode the exact recipient URL
    // as a QR image, decode it back, then act only on the decoded value.
    private void scanRegisterAndPull(ManagedQrSync manager, String id,
            ManagedQr.Entry pending) throws Exception {
        String scanned = scanQr(pending.recipientUrl());
        require(scanned.equals(pending.recipientUrl()), "Scanned QR URL mismatch");
        String token = scanned.substring(scanned.lastIndexOf(47) + 1);
        require(token.equals(pending.token()), "Scanned QR token mismatch");
        JSONObject guestState = guest(token, 200);
        require(guestState.getBoolean("ready"), "Scanned QR not ready");
        String publicKey = guestState.getString("publicKey");
        require(!publicKey.isEmpty(), "Guest page has no registration key");
        registerRecipient(token, publicKey);
        List<DeliveryRequest.RegisteredRecipient> pulled = manager.registrations(id);
        require(pulled.size() == 1, "Pulled registration count " + pulled.size());
        var recipient = pulled.get(0);
        require(recipient.channel() == DeliveryChannel.EMAIL,
                "Pulled registration channel mismatch");
        require("proof-recipient@example.com".equals(recipient.identifier()),
                "Pulled registration identifier mismatch");
        require(recipient.consentEpochMillis() > 0, "Pulled registration has no consent");
    }

    private String scanQr(String payload) throws Exception {
        BitMatrix matrix = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 512, 512);
        int[] pixels = new int[matrix.getWidth() * matrix.getHeight()];
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                pixels[y * matrix.getWidth() + x] = matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        var source = new RGBLuminanceSource(matrix.getWidth(), matrix.getHeight(), pixels);
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }

    // Mirror resolver/registration_page.py: ECDH P-256 + HKDF-SHA256 +
    // AES-256-GCM, AAD bound to the token, base64url without padding.
    private void registerRecipient(String token, String publicKey) throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var ephemeral = generator.generateKeyPair();
        var ownerKey = KeyFactory.getInstance("EC").generatePublic(
                new X509EncodedKeySpec(Base64.getUrlDecoder().decode(publicKey)));
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ephemeral.getPrivate());
        agreement.doPhase(ownerKey, true);
        byte[] shared = agreement.generateSecret();
        byte[] info = ("beatdrop-registration-v1").getBytes(StandardCharsets.UTF_8);
        byte[] key = hkdf(shared, token.getBytes(StandardCharsets.UTF_8), info);
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        String plaintext = new JSONObject()
                .put("channel", "email")
                .put("identifier", "proof-recipient@example.com")
                .put("consent", true)
                .put("consentEpochMillis", System.currentTimeMillis())
                .toString();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        cipher.updateAAD(token.getBytes(StandardCharsets.UTF_8));
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        var encoder = Base64.getUrlEncoder().withoutPadding();
        JSONObject body = new JSONObject()
                .put("ephemeralKey", encoder.encodeToString(ephemeral.getPublic().getEncoded()))
                .put("iv", encoder.encodeToString(iv))
                .put("ciphertext", encoder.encodeToString(ciphertext));
        HttpURLConnection connection = (HttpURLConnection) new URL(
                ORIGIN + "/api/register/" + token).openConnection();
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = connection.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int status = connection.getResponseCode();
        require(status == 200 || status == 201, "Registration rejected: " + status);
    }

    private byte[] hkdf(byte[] ikm, byte[] salt, byte[] info) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info);
        mac.update((byte) 1);
        return mac.doFinal();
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
