package com.alroy.beatdrop;

import java.util.List;
import java.util.Map;

final class RecipientsTest {
    private static final String A = "content://media/external/video/media/1";
    private static final String B = "content://media/external/video/media/2";
    public static void main(String[] args) {
        expect(Recipients.parse(" Ana \n Ben\nAna\n").equals(List.of("Ana", "Ben")));
        expect(Recipients.parse(" \n ").isEmpty());
        Map<String, List<String>> grouped = Recipients.groups(List.of(A, A, B),
                Map.of(A, List.of("Ana", "Ben"), B, List.of("Ana")));
        expect(grouped.get("Ana").equals(List.of(A, B)));
        expect(grouped.get("Ben").equals(List.of(A)));
        expect(Recipients.groups(List.of(A), Map.of(B, List.of("Ana"))).isEmpty());
        try { Recipients.parse("x".repeat(101)); throw new AssertionError("long label"); }
        catch (IllegalArgumentException expected) { }
    }
    private static void expect(boolean value) { if (!value) throw new AssertionError("recipient invariant"); }
}
