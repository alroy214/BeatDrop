package com.alroy.beatdrop;

final class DriveLinkReviewTest {
    public static void main(String[] args) {
        String video = "content://media/external/video/media/42";
        String other = "content://media/external/video/media/43";
        String link = "https://drive.google.com/file/d/Synthetic/view";
        DriveLinkReview retained = new DriveLinkReview();
        if (retained.forVideo(video) != null) throw new AssertionError("Unconfirmed link");
        retained.remember(video, link);
        if (!link.equals(retained.forVideo(video))) throw new AssertionError("Selected link lost");
        if (retained.forVideo(other) != null) throw new AssertionError("Link leaked across videos");
        if (new DriveLinkReview().forVideo(video) != null) throw new AssertionError("Fresh session not empty");
    }
}
