package com.alroy.beatdrop;
import java.time.*;
import java.util.*;
public class BacklogTest {
    static void check(boolean value, String msg) { if (!value) throw new AssertionError(msg); }
    public static void main(String[] args) {
        staleCompletionsCannotReplaceTheCurrentBacklog();
        daylightSavingAmbiguityDoesNotSuggestTheWrongVideo();
        String chat="13/12/2026, 22:18 - Me: 050-000-0001\n13/12/2026, 22:20 - Me: 22:14 +972 50 000 0002\n14/12/2026, 00:02 - Me: 23:58 0500000003\n14/12/2026, 00:05 - Me: https://example.test/0500000004\n[14/12/2026, 12:30:15 AM] Me: 0500000005\n14/12/2026, 01:00 - Me: 00:45 01:00 0500000006\n14/12/2026, 01:01 - Me: 0500000001\n0500000002";
        var p = Backlog.parse(chat,true);
        check(p.entries().size()==6,"six phone entries");
        check(p.entries().get(0).phone().equals("0500000001"),"local number normalization");
        check(p.entries().get(1).phone().equals("+972500000002"),"international normalization");
        check(p.entries().get(2).matchTime().equals(LocalDateTime.of(2026,12,13,23,58)),"midnight rollover");
        check(p.entries().get(3).matchTime().getHour()==0,"12-hour AM");
        ZoneId z=ZoneId.of("Asia/Jerusalem");
        var videos=List.of(new Backlog.Video("a","a",LocalDateTime.of(2026,12,13,22,14).atZone(z).toInstant(),180000), new Backlog.Video("b","b",LocalDateTime.of(2026,12,13,22,18,30).atZone(z).toInstant(),120000),new Backlog.Video("c","c",LocalDateTime.of(2026,12,13,22,10).atZone(z).toInstant(),60000));
        var matches=Backlog.match(p.entries(),videos,z,Duration.ofMinutes(15));
        check(matches.get(0).candidates().size()==2,"future clip excluded");
        check(matches.get(0).candidates().get(0).video().id().equals("a"),"closest clip first");
        check(matches.get(1).candidates().get(0).distanceSeconds()==0,"explicit time inside clip");
        check(matches.get(2).candidates().isEmpty(),"no candidate across unmatched time");
        check(Backlog.parse("12/13/26, 10:15 PM - Me: 0500000001",false).entries().get(0).matchTime().getHour()==22,"US dates");
        check(Backlog.normalize("001234567890").equals("+1234567890"),"international prefix");
        System.out.println("PASS: offline parser/matcher assertions");
    }
    private static void daylightSavingAmbiguityDoesNotSuggestTheWrongVideo() {
        ZoneId zone = ZoneId.of("America/New_York");
        var input = Backlog.parse("08/03/2026, 02:30 - Me: 0500000001\n"
                + "01/11/2026, 01:30 - Me: 0500000002\n"
                + "01/11/2026, 03:30 - Me: 0500000003", true);
        var clips = List.of(
                new Backlog.Video("gap", "gap", Instant.parse("2026-03-08T07:30:00Z"), 30_000),
                new Backlog.Video("earlier", "earlier", Instant.parse("2026-11-01T05:30:00Z"), 30_000),
                new Backlog.Video("later", "later", Instant.parse("2026-11-01T06:30:00Z"), 30_000),
                new Backlog.Video("unique", "unique", Instant.parse("2026-11-01T08:30:00Z"), 30_000));
        var matches = Backlog.match(input.entries(), clips, zone, Duration.ofMinutes(15));
        check(matches.size() == 3, "ambiguous and nonexistent chat entries remain selectable");
        check(matches.get(0).timeNotUnique() && matches.get(0).candidates().isEmpty(), "do not advance a nonexistent local time");
        check(matches.get(1).timeNotUnique() && matches.get(1).candidates().isEmpty(), "do not choose a repeated local time");
        check(!matches.get(2).timeNotUnique() && matches.get(2).candidates().get(0).video().id().equals("unique"), "ordinary time still matches");
    }
    private static void staleCompletionsCannotReplaceTheCurrentBacklog() {
        var gate = new Backlog.LatestOperation();
        var shown = new ArrayList<String>();
        Object scan = gate.begin();
        Object importFile = gate.begin();
        gate.completeIfCurrent(scan, () -> shown.add("stale scan before import"));
        gate.completeIfCurrent(importFile, () -> shown.add("new import"));
        gate.completeIfCurrent(scan, () -> shown.add("stale scan after import"));
        Object nextScan = gate.begin();
        // A cancelled document picker supplies no new import token.
        gate.completeIfCurrent(nextScan, () -> shown.add("scan after picker cancel"));
        Object pending = gate.begin();
        gate.invalidate();
        gate.completeIfCurrent(pending, () -> shown.add("destroyed screen"));
        check(shown.equals(List.of("new import", "scan after picker cancel")), "ignore stale backlog callbacks");
    }
}
