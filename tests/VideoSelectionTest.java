package com.alroy.beatdrop;

import java.util.List;

final class VideoSelectionTest {
    private static final String A = "content://media/external/video/media/1";
    private static final String B = "content://media/external/video/media/2";
    public static void main(String[] args) {
        VideoSelection marks = new VideoSelection(List.of(A, A, "https://example.invalid"));
        expect(marks.snapshot().equals(List.of(A)));
        marks.setMarked(B, true);
        marks.setMarked(B, true);
        expect(marks.snapshot().equals(List.of(A, B)));
        expect(!marks.allAvailable(List.of(A)));
        expect(marks.allAvailable(List.of(B, A)));
        List<String> reviewed = marks.snapshot();
        expect(marks.matchesReview(reviewed, List.of(B, A)));
        expect(marks.matchesRecipientReview(reviewed, List.of(B), List.of(B), List.of(B)));
        expect(!marks.matchesRecipientReview(reviewed, List.of(B), List.of(A), List.of(A, B)));
        expect(!marks.matchesRecipientReview(reviewed, List.of(B), null, List.of(A, B)));
        expect(!marks.matchesRecipientReview(reviewed, List.of(B), List.of(B), List.of(A)));
        expect(!marks.matchesRecipientReview(List.of(B, A), List.of(B), List.of(B), List.of(A, B)));
        expect(!marks.matchesReview(reviewed, List.of(A)));
        expect(!new VideoSelection(List.of(B, A)).matchesReview(reviewed, List.of(A, B)));
        marks.setMarked(A, false);
        expect(!marks.contains(A) && marks.contains(B));
        expect(!marks.matchesReview(reviewed, List.of(A, B)));
        expect(new VideoSelection(marks.snapshot()).snapshot().equals(List.of(B)));
        try { marks.setMarked("file:///tmp/video.mp4", true); throw new AssertionError("invalid accepted"); }
        catch (IllegalArgumentException expected) { }
        marks.clear();
        expect(marks.snapshot().isEmpty());
        VideoSelection migrated = VideoSelection.fromStored(null, List.of(B, "not a video", A, B));
        expect(migrated.snapshot().equals(List.of(A, B)));
        VideoSelection ordered = new VideoSelection(List.of(B, A));
        expect(VideoSelection.fromStored(ordered.orderedStorage(), List.of(A, B)).snapshot()
                .equals(List.of(B, A)));
        expect(VideoSelection.fromStored("", List.of(A, B)).snapshot().isEmpty());
    }
    private static void expect(boolean value) { if (!value) throw new AssertionError("selection invariant"); }
}
