package com.alroy.beatdrop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal strict JSON for the delivery queue and handoff files. Pure Java so
 * the fast gate can test it; org.json is Android-only. Values are
 * Map/List/String/Long/Boolean/null. Anything malformed fails closed.
 */
final class DeliveryJson {
    private static final int MAX_DEPTH = 32;
    private static final int MAX_LENGTH = 1_048_576;

    private DeliveryJson() {}

    static Object parse(String raw) {
        if (raw == null || raw.length() > MAX_LENGTH)
            throw new IllegalArgumentException("JSON missing or too large");
        Parser parser = new Parser(raw);
        Object value = parser.value(0);
        parser.ws();
        if (!parser.end()) throw new IllegalArgumentException("Trailing JSON content");
        return value;
    }

    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(out, value, 0);
        return out.toString();
    }

    private static void writeValue(StringBuilder out, Object value, int depth) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("JSON too deep");
        if (value == null) out.append("null");
        else if (value instanceof String text) writeString(out, text);
        else if (value instanceof Number || value instanceof Boolean) out.append(value);
        else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key))
                    throw new IllegalArgumentException("JSON key must be a string");
                if (!first) out.append(',');
                first = false;
                writeString(out, key);
                out.append(':');
                writeValue(out, entry.getValue(), depth + 1);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                writeValue(out, list.get(i), depth + 1);
            }
            out.append(']');
        } else throw new IllegalArgumentException("Unsupported JSON value");
    }

    private static void writeString(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    private static final class Parser {
        private final String raw;
        private int pos;

        Parser(String raw) { this.raw = raw; }

        boolean end() { return pos >= raw.length(); }

        void ws() {
            while (pos < raw.length() && " \t\n\r".indexOf(raw.charAt(pos)) >= 0) pos++;
        }

        private char peek() {
            ws();
            if (end()) throw new IllegalArgumentException("Unexpected end of JSON");
            return raw.charAt(pos);
        }

        private void expect(char c) {
            if (peek() != c) throw new IllegalArgumentException("Expected '" + c + "' in JSON");
            pos++;
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) throw new IllegalArgumentException("JSON too deep");
            return switch (peek()) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Object literal(String text, Object value) {
            if (!raw.startsWith(text, pos))
                throw new IllegalArgumentException("Invalid JSON literal");
            pos += text.length();
            return value;
        }

        private Map<String, Object> object(int depth) {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            if (peek() == '}') { pos++; return map; }
            while (true) {
                String key = string();
                expect(':');
                if (map.containsKey(key))
                    throw new IllegalArgumentException("Duplicate JSON key");
                map.put(key, value(depth + 1));
                char next = peek();
                pos++;
                if (next == '}') return map;
                if (next != ',') throw new IllegalArgumentException("Expected ',' in JSON");
            }
        }

        private List<Object> array(int depth) {
            expect('[');
            List<Object> list = new ArrayList<>();
            if (peek() == ']') { pos++; return list; }
            while (true) {
                list.add(value(depth + 1));
                char next = peek();
                pos++;
                if (next == ']') return list;
                if (next != ',') throw new IllegalArgumentException("Expected ',' in JSON");
            }
        }

        private String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                if (end()) throw new IllegalArgumentException("Unterminated JSON string");
                char c = raw.charAt(pos++);
                if (c == '"') return out.toString();
                if (c < 0x20) throw new IllegalArgumentException("Control character in JSON string");
                if (c != '\\') { out.append(c); continue; }
                if (end()) throw new IllegalArgumentException("Unterminated JSON escape");
                char esc = raw.charAt(pos++);
                switch (esc) {
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case '/' -> out.append('/');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> out.append(unicode());
                    default -> throw new IllegalArgumentException("Invalid JSON escape");
                }
            }
        }

        private char unicode() {
            if (pos + 4 > raw.length())
                throw new IllegalArgumentException("Invalid JSON unicode escape");
            int code = 0;
            for (int i = 0; i < 4; i++) {
                int digit = Character.digit(raw.charAt(pos++), 16);
                if (digit < 0) throw new IllegalArgumentException("Invalid JSON unicode escape");
                code = code * 16 + digit;
            }
            return (char) code;
        }

        private Long number() {
            int start = pos;
            if (!end() && raw.charAt(pos) == '-') pos++;
            int digits = 0;
            while (!end() && Character.isDigit(raw.charAt(pos))) { pos++; digits++; }
            if (digits == 0) throw new IllegalArgumentException("Invalid JSON value");
            if (!end() && ".eE".indexOf(raw.charAt(pos)) >= 0)
                throw new IllegalArgumentException("Non-integer JSON number unsupported");
            try {
                return Long.valueOf(raw.substring(start, pos));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("JSON number out of range", e);
            }
        }
    }
}
