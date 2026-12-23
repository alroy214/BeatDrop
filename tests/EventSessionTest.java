package com.alroy.beatdrop;
import java.util.List;
final class EventSessionTest {
    private static final String A = "content://media/external/video/media/1";
    private static final String B = "content://media/external/video/media/2";
    public static void main(String[] args) {
        expect(EventSession.newVideos(List.of(A), List.of(B, A, B)).equals(List.of(B)));
        expect(EventSession.newVideos(List.of(A), List.of(A)).isEmpty());
        expect(EventSession.newVideos(List.of(), List.of("invalid", A)).equals(List.of(A)));
        expect(EventSession.newVideos(List.of(A), List.of()).isEmpty());
        expect(EventSession.restoreEventOnly(true, null));
        expect(!EventSession.restoreEventOnly(true, false));
        expect(EventSession.restoreEventOnly(true, true));
        expect(!EventSession.restoreEventOnly(false, true));
        expect(!EventSession.restoreEventOnly(false, null));
    }
    private static void expect(boolean v) { if (!v) throw new AssertionError("event boundary"); }
}
