package com.alroy.beatdrop;

final class ManagedQrTest {
    public static void main(String[] args) {
        var entry = ManagedQr.create("https://resolver.example.invalid/");
        var retry = ManagedQr.create("https://resolver.example.invalid");
        check(!entry.token().equals(entry.owner()) && !entry.token().equals(retry.token()));
        reject(entry::recipientUrl); check(entry.previewUrl().equals("https://resolver.example.invalid/v/" + entry.token()));
        reject(() -> ManagedQr.acknowledge(entry, ManagedQr.Action.RESERVE, true, false));
        var reserved = ManagedQr.acknowledge(entry, ManagedQr.Action.RESERVE, true, true);
        check(reserved.recipientUrl().equals("https://resolver.example.invalid/v/" + entry.token()));
        check(!reserved.recipientUrl().contains(entry.owner()));
        var publishing = ManagedQr.beginPublish(reserved);
        reject(publishing::recipientUrl);
        reject(() -> ManagedQr.acknowledge(publishing, ManagedQr.Action.PUBLISH, false, true));
        var published = ManagedQr.acknowledge(publishing, ManagedQr.Action.PUBLISH, true, true);
        check(published.recipientUrl().equals(reserved.recipientUrl()));
        var revoke = ManagedQr.beginRevoke(published);
        reject(revoke::recipientUrl);
        reject(() -> ManagedQr.acknowledge(revoke, ManagedQr.Action.REVOKE, true, false));
        reject(() -> ManagedQr.acknowledge(revoke, ManagedQr.Action.PUBLISH, true, true));
        var revoked = ManagedQr.acknowledge(revoke, ManagedQr.Action.REVOKE, true, true);
        reject(revoked::recipientUrl);
        reject(() -> ManagedQr.beginPublish(revoked));
        check(ManagedQr.providerLink("https://drive.google.com/file/d/Synthetic_123/preview?usp=sharing")
                .equals("https://drive.google.com/file/d/Synthetic_123/view"));
        check(ManagedQr.providerLink("https://drive.google.com/open?id=Synthetic_123")
                .equals("https://drive.google.com/file/d/Synthetic_123/view"));
        check(ManagedQr.providerLink("https://drive.google.com/file/d/Synthetic_123/view?usp=sharing&resourcekey=0-Test_Key")
                .equals("https://drive.google.com/file/d/Synthetic_123/view?resourcekey=0-Test_Key"));
        reject(() -> ManagedQr.providerLink("https://drive.google.com/file/d/Synthetic_123/view?resourcekey=one&resourcekey=two"));
        reject(() -> ManagedQr.providerLink("https://drive.google.com/file/d/Synthetic_123/view?resourcekey=one%26redirect"));
        reject(() -> ManagedQr.providerLink("https://resolver.example.invalid/r/abcdefghijklmnop"));
        reject(() -> ManagedQr.providerLink("https://drive.google.com.example.invalid/file/d/Synthetic_123/view"));
        reject(() -> ManagedQr.trustedOrigin("http://resolver.example.invalid/"));
        reject(() -> ManagedQr.trustedOrigin("https://owner@resolver.example.invalid/"));
        var canonical = ManagedQr.create(ManagedQr.DEFAULT_ORIGIN);
        check(ManagedQr.DEFAULT_ORIGIN.equals("https://beatdrop.web.app"));
        check(ManagedQr.firebase(canonical.origin()));
        check(canonical.previewUrl().equals("https://beatdrop.web.app/qr/" + canonical.token()));
        reject(canonical::recipientUrl);
        var canonicalReserved = ManagedQr.acknowledge(canonical, ManagedQr.Action.RESERVE, true, true);
        check(canonicalReserved.recipientUrl().equals(canonical.previewUrl()));
        var canonicalReady = ManagedQr.acknowledge(ManagedQr.beginPublish(canonicalReserved),
                ManagedQr.Action.PUBLISH, true, true);
        check(canonicalReady.recipientUrl().equals(canonicalReserved.recipientUrl()));
        var legacy = new ManagedQr.Entry("https://beatdrop-qr.web.app", canonical.token(),
                canonical.owner(), ManagedQr.State.PENDING, canonical.publicKey(), canonical.privateKey());
        check(ManagedQr.firebase(legacy.origin()));
        check(legacy.recipientUrl().equals("https://beatdrop-qr.web.app/v/" + canonical.token()));
        check(!ManagedQr.firebase("https://beatdrop.web.app.example.invalid"));
        check(!ManagedQr.firebase("https://resolver.example.invalid"));
        reject(() -> ManagedQr.providerLink(canonicalReserved.recipientUrl()));
        reject(() -> ManagedQr.providerLink(legacy.recipientUrl()));
        System.out.println("ManagedQrTest OK");
    }
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    private static void reject(Runnable callback) {
        try { callback.run(); throw new AssertionError("Operation should have failed"); }
        catch (IllegalArgumentException | IllegalStateException expected) { }
    }
}
