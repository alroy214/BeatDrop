package com.alroy.beatdrop;
final class PhotosLinkTest {
    public static void main(String[] args) {
        ok("https://photos.app.goo.gl/Abc_123");
        ok("https://photos.google.com/share/Abc_123?key=xyz");
        bad(null); bad(""); bad("http://photos.app.goo.gl/Abc");
        bad("https://photos.app.goo.gl.evil.invalid/Abc");
        bad("https://photos.app.goo.gl@evil.invalid/Abc");
        bad("https://evil.invalid@photos.app.goo.gl/Abc");
        bad("https://photos.google.com/photo/Abc");
        bad("https://photos.app.goo.gl/Abc#fragment");
        bad("https://photos.app.goo.gl:443/Abc");
        bad("https://photos.google.com/share/Abc?next=https://evil.invalid");
        bad("https://photos.app.goo.gl/Abc\nhttps://evil.invalid");
    }
    private static void ok(String v) { if (!PhotosLink.validate(v).equals(v)) throw new AssertionError("valid rejected"); }
    private static void bad(String v) {
        try { PhotosLink.validate(v); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
