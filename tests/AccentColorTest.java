package com.alroy.beatdrop;
final class AccentColorTest {
    public static void main(String[] args) {
        expect(AccentColor.parse("#00ff80") == AccentColor.rgb(0,255,128));
        expect(AccentColor.hex(0xff00ff80).equals("#00FF80"));
        expect(AccentColor.text(0xffffffff) == 0xff000000);
        expect(AccentColor.text(0xff000000) == 0xffffffff);
        reject(() -> AccentColor.parse("123")); reject(() -> AccentColor.rgb(256,0,0));
    }
    private static void expect(boolean value) { if (!value) throw new AssertionError("color"); }
    private static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) {}
    }
}
