package com.alroy.beatdrop;

/** Activity-scoped memory of the confirmed link, bound to exactly the selected video. */
final class DriveLinkReview {
    private String video;
    private String link;

    void remember(String selectedVideo, String confirmedLink) {
        video = selectedVideo;
        link = confirmedLink;
    }

    String forVideo(String selectedVideo) {
        return video != null && video.equals(selectedVideo) ? link : null;
    }
}
