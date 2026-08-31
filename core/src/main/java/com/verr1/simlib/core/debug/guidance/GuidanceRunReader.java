package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.math.Vec3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON reader for recorded guidance runs (offline analysis and replay assertions).
 * Parses the {@link MissileRunRecorder} format into plain maps/lists; no external
 * dependency, only what the recorder writes.
 */
public final class GuidanceRunReader {

    public record ParsedRun(
            Map<String, Object> header,
            List<Map<String, Object>> frames,
            List<Map<String, Object>> events,
            Map<String, Object> outcome
    ) {
    }

    public static ParsedRun read(Path runFile) {
        try {
            return parse(Files.readString(runFile));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static ParsedRun parse(String json) {
        Map<String, Object> root = (Map<String, Object>) new Parser(json).parseValue();
        return new ParsedRun(
                (Map<String, Object>) root.getOrDefault("header", Map.of()),
                (List<Map<String, Object>>) root.getOrDefault("frames", List.of()),
                (List<Map<String, Object>>) root.getOrDefault("events", List.of()),
                (Map<String, Object>) root.getOrDefault("outcome", Map.of())
        );
    }

    public static Vec3d vector(Object node) {
        List<?> list = (List<?>) node;
        return new Vec3d(
                ((Number) list.get(0)).doubleValue(),
                ((Number) list.get(1)).doubleValue(),
                ((Number) list.get(2)).doubleValue()
        );
    }

    /** Coordinates are recorder-formatted (%.3f), so equality is compared at 0.5 mm. */
    private static final class Parser {
        private final String text;
        private int pos;

        private Parser(String text) {
            this.text = text;
        }

        Object parseValue() {
            skipWhitespace();
            char c = peek();
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                expect('}');
                return map;
            }
            while (true) {
                String key = parseString();
                skipWhitespace();
                expect(':');
                map.put(key, parseValue());
                skipWhitespace();
                if (peek() == ',') {
                    expect(',');
                    skipWhitespace();
                    continue;
                }
                expect('}');
                return map;
            }
        }

        private List<Object> parseArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                expect(']');
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWhitespace();
                if (peek() == ',') {
                    expect(',');
                    continue;
                }
                expect(']');
                return list;
            }
        }

        private String parseString() {
            skipWhitespace();
            expect('"');
            StringBuilder builder = new StringBuilder();
            while (text.charAt(pos) != '"') {
                char c = text.charAt(pos++);
                if (c == '\\') {
                    char esc = text.charAt(pos++);
                    builder.append(switch (esc) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        case '"' -> '"';
                        case '\\' -> '\\';
                        case 'u' -> {
                            String hex = text.substring(pos, pos + 4);
                            pos += 4;
                            yield (char) Integer.parseInt(hex, 16);
                        }
                        default -> esc;
                    });
                } else {
                    builder.append(c);
                }
            }
            expect('"');
            return builder.toString();
        }

        private Object parseNumber() {
            int start = pos;
            while (pos < text.length() && (Character.isDigit(text.charAt(pos))
                    || "-+.eE".indexOf(text.charAt(pos)) >= 0)) {
                pos++;
            }
            return Double.parseDouble(text.substring(start, pos));
        }

        private Object literal(String word, Object value) {
            if (!text.startsWith(word, pos)) {
                throw new IllegalArgumentException("expected " + word + " at " + pos);
            }
            pos += word.length();
            return value;
        }

        private char peek() {
            skipWhitespace();
            return text.charAt(pos);
        }

        private void expect(char c) {
            if (text.charAt(pos) != c) {
                throw new IllegalArgumentException("expected '" + c + "' at " + pos);
            }
            pos++;
        }

        private void skipWhitespace() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
        }
    }
}
