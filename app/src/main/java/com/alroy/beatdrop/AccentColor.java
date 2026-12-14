package com.alroy.beatdrop;

import java.util.Locale;

/** Opaque RGB accent, with WCAG contrast for primary action text. */
final class AccentColor {
    private AccentColor() {}
    static int parse(String raw) {
        String hex = raw.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (!hex.matches("[0-9A-Fa-f]{6}")) throw new IllegalArgumentException("Expected six hex digits");
        return 0xff000000 | Integer.parseInt(hex, 16);
    }
    static String hex(int color) { return String.format(Locale.ROOT, "#%06X", color & 0xffffff); }
    static int rgb(int r, int g, int b) {
        if ((r | g | b) < 0 || r > 255 || g > 255 || b > 255)
            throw new IllegalArgumentException("RGB range");
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }
    static int text(int color) {
        double luminance = 0.2126 * linear((color >> 16) & 255)
                + 0.7152 * linear((color >> 8) & 255) + 0.0722 * linear(color & 255);
        return luminance > 0.179 ? 0xff000000 : 0xffffffff;
    }
    private static double linear(int value) {
        double x = value / 255.0;
        return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    }
}
