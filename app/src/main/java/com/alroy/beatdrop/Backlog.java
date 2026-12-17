package com.alroy.beatdrop;

import java.time.*;
import java.util.*;
import java.util.regex.*;

/** Offline-only matching. Never treats a candidate as permission to share. */
public final class Backlog {
    private Backlog() {}

    /** Main-thread gate for asynchronous import/scan results. */
    static final class LatestOperation {
        private Object current;

        Object begin() {
            current = new Object();
            return current;
        }

        void invalidate() { current = null; }

        void completeIfCurrent(Object token, Runnable update) {
            if (token != null && token == current) update.run();
        }
    }
    private static final Pattern HEADER = Pattern.compile("^\\[?(\\d{1,2})[./-](\\d{1,2})[./-](\\d{2,4}),?\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\s*(AM|PM))?\\]?\\s*(?:[-–]\\s*)?(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE = Pattern.compile("(?<![\\p{L}\\d])(?:\\+\\d[\\d ()-]{6,22}\\d|0\\d[\\d ()-]{6,16}\\d)(?!\\d)");
    private static final Pattern EXPLICIT = Pattern.compile("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)");
    private static final Pattern URL = Pattern.compile("(?i)https?://\\S+");
    public record Entry(LocalDateTime messageTime, LocalDateTime matchTime, String phone, boolean explicitTime) {}
    public record Video(String id, String name, Instant start, long durationMillis) {
        public Instant end() { return start.plusMillis(Math.max(0, durationMillis)); }
    }
    public record Candidate(Video video, long distanceSeconds) {}
    public record Match(Entry entry, List<Candidate> candidates, boolean timeNotUnique) {}
    public record ParseResult(List<Entry> entries, int skippedLines) {}

    public static ParseResult parse(String input, boolean dayFirst) {
        List<Entry> result = new ArrayList<>();
        LocalDateTime stamp = null;
        int skipped = 0;
        for (String raw : input.split("\\R")) {
            String line = raw.replaceAll("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]", "").trim();
            if (line.isEmpty()) continue;
            Matcher h = HEADER.matcher(line);
            if (h.matches()) {
                stamp = null;
                try {
                    int a = Integer.parseInt(h.group(1)), b = Integer.parseInt(h.group(2)), year = Integer.parseInt(h.group(3));
                    if (year < 100) year += 2000;
                    int hour = Integer.parseInt(h.group(4));
                    if (h.group(7) != null) {
                        if (hour < 1 || hour > 12) throw new DateTimeException("Invalid 12-hour clock");
                        hour = hour % 12 + (h.group(7).equalsIgnoreCase("PM") ? 12 : 0);
                    }
                    stamp = LocalDateTime.of(year, dayFirst ? b : a, dayFirst ? a : b, hour, Integer.parseInt(h.group(5)), h.group(6) == null ? 0 : Integer.parseInt(h.group(6)));
                } catch (RuntimeException invalidDate) { skipped++; continue; }
                line = h.group(8);
                int senderSeparator = line.indexOf(": ");
                if (senderSeparator >= 0) line = line.substring(senderSeparator + 2);
                else { stamp = null; skipped++; continue; }
            }
            if (stamp == null) { skipped++; continue; }
            line = URL.matcher(line).replaceAll(" ");
            Matcher t = EXPLICIT.matcher(line);
            LocalDateTime explicit = null;
            if (t.find()) {
                LocalTime time = LocalTime.of(Integer.parseInt(t.group(1)), Integer.parseInt(t.group(2)));
                if (t.find()) { skipped++; continue; }
                LocalDateTime base = stamp.toLocalDate().atTime(time);
                LocalDateTime reference = stamp;
                explicit = List.of(base.minusDays(1), base, base.plusDays(1)).stream().min(Comparator.comparingLong(x -> Math.abs(Duration.between(reference, x).toSeconds()))).orElse(base);
            }
            Matcher p = PHONE.matcher(line);
            boolean found = false;
            while (p.find()) {
                String number = normalize(p.group());
                if (number != null) { result.add(new Entry(stamp, explicit == null ? stamp : explicit, number, explicit != null)); found = true; }
            }
            if (!found) skipped++;
        }
        return new ParseResult(List.copyOf(new LinkedHashSet<>(result)), skipped);
    }
    public static String normalize(String raw) {
        String d = raw.replaceAll("[^0-9+]", "");
        if (d.startsWith("+")) return d.matches("\\+[1-9]\\d{7,14}") ? d : null;
        if (d.startsWith("00")) return normalize("+" + d.substring(2));
        return d.matches("0\\d{8,10}") ? d : null;
    }
    public static List<Match> match(List<Entry> entries, List<Video> videos, ZoneId zone, Duration window) {
        List<Match> out = new ArrayList<>();
        for (Entry e : entries) {
            List<ZoneOffset> offsets = zone.getRules().getValidOffsets(e.matchTime);
            if (offsets.size() != 1) {
                // A chat export has no offset. A clock change can make its local time
                // ambiguous or nonexistent. Keep the entry but do not suggest a clip.
                out.add(new Match(e, List.of(), true));
                continue;
            }
            Instant event = e.matchTime.toInstant(offsets.get(0));
            List<Candidate> candidates = new ArrayList<>();
            for (Video v : videos) {
                if (!e.explicitTime && v.start.isAfter(event)) continue;
                long distance = event.isBefore(v.start) ? Duration.between(event, v.start).toSeconds() : event.isAfter(v.end()) ? Duration.between(v.end(), event).toSeconds() : 0;
                if (distance <= window.toSeconds()) candidates.add(new Candidate(v, distance));
            }
            candidates.sort(Comparator.comparingLong(Candidate::distanceSeconds).thenComparing(c -> c.video.id));
            out.add(new Match(e, List.copyOf(candidates), false));
        }
        return List.copyOf(out);
    }
}
