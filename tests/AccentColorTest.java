package com.alroy.beatdrop;
final class AccentColorTest {
    public static void main(String[] args) {
        expect(AccentColor.parse("#00ff80") == AccentColor.rgb(0,255,128));
        expect(AccentColor.hex(0xff00ff80).equals("#00FF80"));
        expect(AccentColor.text(0xffffffff) == 0xff000000);
        expect(AccentColor.text(0xff000000) == 0xffffffff);
        reject(() -> AccentColor.parse("123")); reject(() -> AccentColor.rgb(256,0,0));
        // Filled-button text and outlined-button accent stay >= 4.5:1 for
        // any custom/shared accent, on light and dark surfaces and heroes.
        int[] light = {0xfffffbfe, 0xffd6e4f7};
        int[] dark = {0xff141218, 0xff1e4a7a};
        for (int r = 0; r <= 255; r += 17) for (int g = 0; g <= 255; g += 17)
            for (int b = 0; b <= 255; b += 17) {
                int accent = AccentColor.rgb(r, g, b);
                expect(AccentColor.contrast(AccentColor.text(accent), accent) >= 4.5);
                for (int[] backgrounds : new int[][]{light, dark}) {
                    int readable = AccentColor.readableOn(accent, backgrounds);
                    for (int background : backgrounds)
                        expect(AccentColor.contrast(readable, background) >= 4.5);
                }
            }
    }
    private static void expect(boolean value) { if (!value) throw new AssertionError("color"); }
    private static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) {}
    }
}
