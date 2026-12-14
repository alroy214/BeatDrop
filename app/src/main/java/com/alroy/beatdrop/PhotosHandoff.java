package com.alroy.beatdrop;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Accept one explicit Photos URL, never infer a link from an ambiguous payload. */
final class PhotosHandoff {
    private static final Pattern URL = Pattern.compile("https://[^\\s<>]+", Pattern.CASE_INSENSITIVE);
    private PhotosHandoff() {}
    static String link(String text) {
        if (text == null || text.length() > 8192) throw new IllegalArgumentException("Invalid share");
        var matcher = URL.matcher(text);
        String result = null;
        while (matcher.find()) {
            String value = PhotosLink.validate(matcher.group());
            if (result != null && !result.equals(value)) throw new IllegalArgumentException("Multiple links");
            result = value;
        }
        if (result == null) throw new IllegalArgumentException("No link");
        return result;
    }
    static List<String> numbers(List<String> labels) {
        var numbers = new LinkedHashSet<String>();
        for (String label : labels) {
            try { numbers.add("+" + WhatsAppRecipient.digits(label)); }
            catch (IllegalArgumentException ignored) { /* Never guess a country code or resolve names. */ }
        }
        return List.copyOf(numbers);
    }
}
