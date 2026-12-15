package com.alroy.beatdrop;

/** One explicit video URL and user-configured message. Queue snapshots never change with settings. */
final class ShareMessage {
    static final String DEFAULT = "Here's your video!\n{link}";
    private static final int MAX_TEMPLATE = 2000;
    private static final int MAX_MESSAGE = 4096;
    private ShareMessage() {}
    static String template(String raw) {
        if (raw == null || raw.length() > MAX_TEMPLATE) throw new IllegalArgumentException("Message too long");
        int first = raw.indexOf("{link}");
        if (first >= 0 && raw.indexOf("{link}", first + 6) >= 0)
            throw new IllegalArgumentException("Use one link placeholder");
        return raw;
    }
    static String render(String raw, String link) {
        String url = VideoDeliveryLink.validate(link);
        String text = template(raw);
        String message = text.contains("{link}") ? text.replace("{link}", url)
                : text.isBlank() ? url : text + "\n" + url;
        return validate(message, url);
    }
    static String validate(String message, String link) {
        String url = VideoDeliveryLink.validate(link);
        if (message == null || message.length() > MAX_MESSAGE
                || !message.contains(url) || message.indexOf(url) != message.lastIndexOf(url))
            throw new IllegalArgumentException("Expected one matching link");
        return message;
    }
}
