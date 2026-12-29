package com.alroy.beatdrop;

final class PreviewUpdateContractTest {
    private static void expect(boolean value) {
        if (!value) throw new AssertionError("Preview contract");
    }
    private static void reject(Runnable call) {
        try { call.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid Preview contract accepted");
    }
    public static void main(String[] args) {
        // A signed current install returns no offer; an older install may see the valid release.
        expect(PreviewUpdateContract.needsPreviewOffer(734, 100712));
        expect(!PreviewUpdateContract.needsPreviewOffer(734, 100734));
        expect(!PreviewUpdateContract.needsPreviewOffer(734, 100735));
        expect(!PreviewUpdateContract.needsPreviewOffer(PreviewUpdateContract.run("invalid-feed-tag"), 100712));
        // Only an explicit check can continue after the definitive prior failure cleared its session.
        for (int bits = 0; bits < 8; bits++) {
            boolean explicit = (bits & 1) != 0, failed = (bits & 2) != 0, pending = (bits & 4) != 0;
            expect(PreviewUpdateContract.continueAfterFailedRootReadback(explicit, failed, pending)
                    == (explicit && failed && !pending));
        }
        for (String reason : new String[]{"DNS", "TIMEOUT", "CONNECTION"})
            expect(PreviewUpdateContract.isCheckConnectionFailure(reason));
        for (String reason : new String[]{"HTTP_403", "HTTP_429", "HTTP_500", "TLS", "INVALID_DATA",
                "IO", "INSTALLED_IDENTITY", "UNAVAILABLE", null})
            expect(!PreviewUpdateContract.isCheckConnectionFailure(reason));
        int run = PreviewUpdateContract.run("preview-397");
        expect(run == 397);
        expect(PreviewUpdateContract.version(run) == 100397);
        expect(PreviewUpdateContract.versionName(run).equals("0.1.0-preview-397"));
        expect(PreviewUpdateContract.apkName(run).equals("BeatDrop.Preview.397.apk"));
        expect(PreviewUpdateContract.url(run, "SHA256SUMS").endsWith("/preview-397/SHA256SUMS"));
        for (String invalid : new String[]{"v1", "Preview-397", "preview-0397", "preview-0", "preview-1/2",
                "preview-999999999999", "preview-397-extra", "../preview-397"})
            expect(PreviewUpdateContract.run(invalid) == -1);
        String line = "A".repeat(64) + "  BeatDrop.Preview.397.apk";
        expect(PreviewUpdateContract.checksum(line + "\n", run).equals("a".repeat(64)));
        expect(PreviewUpdateContract.checksum(line + "\r\n", run).equals("a".repeat(64)));
        reject(() -> PreviewUpdateContract.checksum(line + "\n" + line, run));
        reject(() -> PreviewUpdateContract.checksum(line.replace("397", "398"), run));
        reject(() -> PreviewUpdateContract.checksum(line.substring(1), run));
        reject(() -> PreviewUpdateContract.url(run, "../BeatDrop.Preview.397.apk"));
        String manifestDigest = "a".repeat(64);
        PreviewUpdateContract.Manifest manifest = PreviewUpdateContract.manifest(
                "{\"run\":780,\"size\":123456,\"sha256\":\"" + manifestDigest + "\"}\n");
        expect(manifest.run == 780 && manifest.size == 123456
                && manifest.digest.equals(manifestDigest));
        expect(PreviewUpdateContract.MANIFEST_URL.endsWith(
                "/preview-channel/preview-update.json"));
        reject(() -> PreviewUpdateContract.manifest("{}"));
        reject(() -> PreviewUpdateContract.manifest(
                "{\"run\":0,\"size\":1,\"sha256\":\"" + manifestDigest + "\"}"));
        reject(() -> PreviewUpdateContract.manifest(
                "{\"run\":780,\"size\":999999999,\"sha256\":\"" + manifestDigest + "\"}"));
        reject(() -> PreviewUpdateContract.manifest(
                "{\"run\":780,\"size\":1,\"sha256\":\"XYZ\"}"));
        for (int flags = 0; flags < 32; flags++) {
            boolean allowed = PreviewUpdateContract.shouldCheckAutomatically(
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                    (flags & 8) != 0, (flags & 16) != 0);
            expect(allowed == (flags == 31));
        }
        // Lifecycle/permission/network loss followed by a genuinely eligible regain.
        boolean previous = false;
        int checks = 0;
        for (boolean eligible : new boolean[]{false, false, true, true, false, false, true, true}) {
            if (PreviewUpdateContract.opensAutomaticWindow(previous, eligible)) checks++;
            previous = eligible;
        }
        expect(checks == 2);
        // All combinations of the passive routing hint. A past grant may request
        // a fresh supervisor after explicit verified consent but is never authority.
        for (int flags = 0; flags < 16; flags++) {
            boolean live = (flags & 1) != 0, granted = (flags & 2) != 0;
            boolean denied = (flags & 4) != 0, visible = (flags & 8) != 0;
            expect(PreviewUpdateContract.rootInstallHint(live, granted, denied, visible)
                    == (live || (!denied && (granted || visible))));
        }
        // Historical Root status remains absent from the actual claim gate. Only
        // a fresh or existing live, resumed, unused, unexpired session can claim.
        for (int flags = 0; flags < 8; flags++) {
            boolean live = (flags & 1) != 0, foreground = (flags & 2) != 0, spent = (flags & 4) != 0;
            expect(PreviewUpdateContract.usableRootGrant(live, foreground, spent, 10, 11) == (flags == 3));
            expect(!PreviewUpdateContract.usableRootGrant(live, foreground, spent, 11, 11));
            expect(!PreviewUpdateContract.usableRootGrant(live, foreground, spent, 12, 11));
        }
        expect(PreviewUpdateContract.isRootId("uid=0(root) gid=0(root)"));
        expect(PreviewUpdateContract.isRootId("  uid=0(root) gid=0(root)\n"));
        for (String id : new String[]{null, "", "uid=10000(app)", "uid=01(root)", "denied uid=0(root)", "uid=0"})
            expect(!PreviewUpdateContract.isRootId(id));
        expect(PreviewUpdateContract.ownerUserUid(10000));
        expect(PreviewUpdateContract.ownerUserUid(19999));
        for (int uid : new int[]{0, 9999, 20000, 110000, 1019999}) expect(!PreviewUpdateContract.ownerUserUid(uid));
        String digest = "a".repeat(64);
        expect(PreviewUpdateContract.rootInstallScalars(1, digest, 100397));
        expect(PreviewUpdateContract.rootInstallScalars(PreviewUpdateContract.MAX_APK, digest, 100397));
        for (long size : new long[]{0, -1, PreviewUpdateContract.MAX_APK + 1})
            expect(!PreviewUpdateContract.rootInstallScalars(size, digest, 100397));
        for (String invalid : new String[]{null, "", digest + "x", "A".repeat(64), "a".repeat(63)+"\n", "../../"})
            expect(!PreviewUpdateContract.rootInstallScalars(1, invalid, 100397));
        for (long version : new long[]{0, 100000, 2100000001L})
            expect(!PreviewUpdateContract.rootInstallScalars(1, digest, version));
        // Exact target bytes, public package/certificate and retained UID/first
        // install time are required. A newer external installation is distinct.
        for (int flags = 0; flags < 8; flags++) {
            boolean official = (flags & 1) != 0, retained = (flags & 2) != 0, match = (flags & 4) != 0;
            expect(PreviewUpdateContract.rootReadback(official, retained, 100398, 100398, match, false, false)
                    == (flags == 7 ? PreviewUpdateContract.RootReadback.VERIFIED : PreviewUpdateContract.RootReadback.PENDING));
            expect(PreviewUpdateContract.rootReadback(official, retained, 100399, 100398, false, false, false)
                    == ((flags & 3) == 3 ? PreviewUpdateContract.RootReadback.SUPERSEDED : PreviewUpdateContract.RootReadback.PENDING));
            expect(PreviewUpdateContract.rootReadback(official, retained, 100397, 100398, false, match, true)
                    == (flags == 7 ? PreviewUpdateContract.RootReadback.FAILED : PreviewUpdateContract.RootReadback.PENDING));
        }
        expect(PreviewUpdateContract.rootReadback(true, true, 100397, 100398, false, true, false)
                == PreviewUpdateContract.RootReadback.PENDING); // Unknown result cannot be retried.
        expect(PreviewUpdateContract.rootReadback(true, true, 100398, 100398, false, true, true)
                == PreviewUpdateContract.RootReadback.PENDING); // Matching version alone is not proof.
        java.util.Map<String,Object> oldAttempt = java.util.Map.of("attempt", "12345678-1234-4123-8123-123456789abc",
                "target", 100398L, "digest", digest, "oldUid", 10001, "oldTime", 42L);
        expect(PreviewUpdateContract.sameRootAttempt(oldAttempt, new java.util.HashMap<>(oldAttempt)));
        java.util.Map<String,Object> successor = new java.util.HashMap<>(oldAttempt);
        successor.put("attempt", "12345678-1234-4123-8123-123456789abd");
        expect(!PreviewUpdateContract.sameRootAttempt(oldAttempt, successor)); // Same target, different local attempt.
        successor = new java.util.HashMap<>(oldAttempt);
        successor.put("terminal", "INSTALL_FAILED");
        expect(!PreviewUpdateContract.sameRootAttempt(oldAttempt, successor)); // Recompute with fresh terminal.
        successor = new java.util.HashMap<>(oldAttempt);
        successor.put("oldUid", 10002);
        expect(!PreviewUpdateContract.sameRootAttempt(oldAttempt, successor));
        expect(!PreviewUpdateContract.sameRootAttempt(oldAttempt, java.util.Map.of("lastDisposition", "VERIFIED")));
        expect(!PreviewUpdateContract.sameRootAttempt(java.util.Map.of("attempt", "not-a-nonce"), java.util.Map.of("attempt", "not-a-nonce")));
        System.out.println("PASS: exact Preview verification, manual install, passive eligibility, live Root claim, exact reconciliation and stale attempt fences");
    }
}
