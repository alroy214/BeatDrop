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
        // Preview 535 screenshot: light accent, dark chosen background.
        // Outlined buttons colored per actual background stay >= 4.5:1 on
        // the page, the card layer and the hero accent container; one
        // color for dark page + light hero cannot, and must not be white.
        int accent = 0xffa6baff, surface = 0xff141a29;
        int card = AccentColor.blend(surface, 0xffffffff, 0.035);
        int hero = AccentColor.blend(surface, accent, 0.30);
        for (int background : new int[]{surface, card, hero}) {
            int readable = AccentColor.readableOn(accent, background);
            expect(AccentColor.contrast(readable, background) >= 4.5);
            expect(AccentColor.contrast(AccentColor.text(background), background) >= 4.5);
        }
        expect(AccentColor.readableOn(accent, surface, 0xff87aef5) != 0xffffffff);
        // Every suggested-theme style pair: hero container + card layer.
        int[][] themes = {{0xff245da4,0xfff2f7ff},{0xffa8cbff,0xff101f33},
            {0xff7048a8,0xfffbf6ff},{0xffd4baff,0xff241b32},
            {0xff376644,0xfff2f7ec},{0xffb0d6a0,0xff1c2b1c},
            {0xffa6baff,0xff141a29},{0xff435ca8,0xfff0f3ff},
            {0xfff0c78c,0xff161616},{0xff80521c,0xfff6f2ec},
            {0xff78d9d0,0xff10282e},{0xff176c68,0xffeaf8f7}};
        for (int[] theme : themes) {
            int text = AccentColor.text(theme[1]);
            int[] backgrounds = {theme[1],
                AccentColor.blend(theme[1], text, 0.035),
                AccentColor.blend(theme[1], theme[0], 0.30)};
            for (int background : backgrounds) {
                expect(AccentColor.contrast(
                        AccentColor.readableOn(theme[0], background), background) >= 4.5);
                expect(AccentColor.contrast(
                        AccentColor.text(background), background) >= 4.5);
            }
            expect(AccentColor.contrast(AccentColor.text(theme[0]), theme[0]) >= 4.5);
        }
    }
    private static void expect(boolean value) { if (!value) throw new AssertionError("color"); }
    private static void reject(Runnable action) {
        try { action.run(); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) {}
    }
}
