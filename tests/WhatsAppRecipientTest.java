package com.alroy.beatdrop;
final class WhatsAppRecipientTest {
    public static void main(String[] args) {
        ok("+1 (202) 555-0100", "12025550100");
        ok("0012025550100", "12025550100");
        bad("02025550100"); bad("12025550100"); bad("+0123456789");
        bad("+12025550100?text=other"); bad("+1"); bad(null);
        bad("+120255501001234567"); bad("Ana");
    }
    private static void ok(String input, String output) {
        if (!output.equals(WhatsAppRecipient.digits(input))) throw new AssertionError("normalization");
    }
    private static void bad(String input) {
        try { WhatsAppRecipient.digits(input); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
