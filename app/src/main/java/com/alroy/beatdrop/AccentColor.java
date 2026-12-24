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
    static double luminance(int color) {
        return 0.2126 * linear((color >> 16) & 255)
                + 0.7152 * linear((color >> 8) & 255) + 0.0722 * linear(color & 255);
    }
    static double contrast(int first, int second) {
        double high = Math.max(luminance(first), luminance(second));
        double low = Math.min(luminance(first), luminance(second));
        return (high + 0.05) / (low + 0.05);
    }
    /** Black or white on this color; the 0.179 crossover keeps both >= 4.5:1. */
    static int text(int color) {
        return luminance(color) > 0.179 ? 0xff000000 : 0xffffffff;
    }
    /**
     * This accent as text/stroke on the given backgrounds (outlined buttons
     * sit on both the surface and the hero primaryContainer). Blends toward
     * black on light backgrounds or white on dark ones until every pair is
     * >= 4.5:1, keeping as much of the chosen hue as readability allows.
     */
    static int readableOn(int color, int... backgrounds) {
        int best = color; double bestMin = -1;
        // Search toward both black and white: the first background alone
        // does not decide the direction when backgrounds disagree.
        for (int target : new int[]{0x000000, 0xffffff}) {
            for (int step = 0; step <= 100; step++) {
                int candidate = blend(color, target, step / 100.0);
                double min = Double.MAX_VALUE;
                for (int background : backgrounds)
                    min = Math.min(min, contrast(candidate, background));
                if (min >= 4.5) return candidate;
                if (min > bestMin) { bestMin = min; best = candidate; }
            }
        }
        // No single color can be >= 4.5:1 on both a near-black and a light
        // background; return the best compromise instead of pure white,
        // which was invisible on the light hero card (Preview 535).
        // Callers color against the button's actual background, where a
        // single background always has a >= 4.5:1 answer.
        return best;
    }
    static int blend(int color, int target, double amount) {
        int r = channel((color >> 16) & 255, (target >> 16) & 255, amount);
        int g = channel((color >> 8) & 255, (target >> 8) & 255, amount);
        int b = channel(color & 255, target & 255, amount);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }
    private static int channel(int from, int to, double amount) {
        return (int) Math.round(from + (to - from) * amount);
    }
    private static double linear(int value) {
        double x = value / 255.0;
        return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    }
}
