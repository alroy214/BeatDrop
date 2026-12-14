package com.alroy.beatdrop;
import java.util.List;
final class PhotosHandoffTest {
    public static void main(String[] args) {
        String link = "https://photos.app.goo.gl/Abc";
        if (!PhotosHandoff.link("Shared from Photos: " + link).equals(link)) throw new AssertionError();
        if (!PhotosHandoff.link(link + "\n" + link).equals(link)) throw new AssertionError();
        reject(link + " https://photos.app.goo.gl/Def");
        reject("https://example.com/Abc"); reject(null);
        if (!PhotosHandoff.numbers(List.of("Dancer", "0501234567", "+1 202 555 0100", "0012025550100"))
                .equals(List.of("+12025550100"))) throw new AssertionError("number normalization");
    }
    private static void reject(String s) {
        try { PhotosHandoff.link(s); throw new AssertionError("Accepted ambiguous input"); }
        catch (IllegalArgumentException expected) {}
    }
}
