package com.alroy.beatdrop;
final class QrIdentityTest {
    public static void main(String[] args) {
        String first = QrIdentity.create();
        if (!QrIdentity.localPayload(first).equals("urn:uuid:" + first)) throw new AssertionError("payload");
        if (first.equals(QrIdentity.create())) throw new AssertionError("duplicate random identity");
        reject("https://example.invalid"); reject(null);
        reject("00000000-0000-0000-0000-000000000000");
    }
    private static void reject(String id) {
        try { QrIdentity.localPayload(id); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) {}
    }
}
