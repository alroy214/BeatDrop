package com.alroy.beatdrop;

final class DriveShareConsentTest {
    public static void main(String[] args) {
        int[] calls = {0};
        Runnable request = () -> calls[0]++;
        var consent = new DriveShareConsent("syntheticVideo");
        // Keeping or dismissing the dialog does not call confirmFor.
        if (calls[0] != 0) throw new AssertionError("Request before explicit confirmation");
        consent.confirmFor("anotherVideo", request);
        if (calls[0] != 0) throw new AssertionError("Confirmation applied to the wrong file");
        consent.confirmFor("syntheticVideo", request);
        consent.confirmFor("syntheticVideo", request);
        if (calls[0] != 1) throw new AssertionError("Expected exactly one request");
    }
}
