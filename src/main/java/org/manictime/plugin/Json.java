package org.manictime.plugin;

import java.util.HashMap;
import java.util.Map;

// The little JSON that the plugin needs, so that it doesn't depend on a library of the IDE: it writes strings and reads
// ManicTime's answer, an object without nested values.
final class Json {
    private final String text;
    private int position;

    private Json(String text) {
        this.text = text;
    }

    static String quote(Object value) {
        if (value == null) {
            return "null";
        }

        String text = value.toString();
        StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c < 0x20) {
                        quoted.append(String.format("\\u%04x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }

    // The object's strings, numbers (as text), booleans and nulls; null when the text is not such an object.
    static Map<String, Object> parseObject(String text) {
        try {
            Json json = new Json(text);
            json.skipSpace();
            Map<String, Object> result = json.readObject();
            json.skipSpace();
            return json.position == text.length() ? result : null;
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            return null;
        }
    }

    private Map<String, Object> readObject() {
        Map<String, Object> result = new HashMap<>();
        expect('{');
        skipSpace();
        if (peek() == '}') {
            position++;
            return result;
        }

        while (true) {
            skipSpace();
            String key = readString();
            skipSpace();
            expect(':');
            skipSpace();
            result.put(key, readValue());
            skipSpace();
            char next = text.charAt(position++);
            if (next == '}') {
                return result;
            }
            if (next != ',') {
                throw new IllegalArgumentException("Expected , or }");
            }
        }
    }

    private Object readValue() {
        char c = peek();
        if (c == '"') {
            return readString();
        }
        if (text.startsWith("true", position)) {
            position += 4;
            return Boolean.TRUE;
        }
        if (text.startsWith("false", position)) {
            position += 5;
            return Boolean.FALSE;
        }
        if (text.startsWith("null", position)) {
            position += 4;
            return null;
        }

        int start = position;
        while (position < text.length() && "+-0123456789.eE".indexOf(text.charAt(position)) >= 0) {
            position++;
        }
        if (start == position) {
            throw new IllegalArgumentException("Expected a value");
        }
        return text.substring(start, position);
    }

    private String readString() {
        expect('"');
        StringBuilder value = new StringBuilder();
        while (true) {
            char c = text.charAt(position++);
            if (c == '"') {
                return value.toString();
            }
            if (c != '\\') {
                value.append(c);
                continue;
            }

            char escaped = text.charAt(position++);
            switch (escaped) {
                case '"', '\\', '/' -> value.append(escaped);
                case 'b' -> value.append('\b');
                case 'f' -> value.append('\f');
                case 'n' -> value.append('\n');
                case 'r' -> value.append('\r');
                case 't' -> value.append('\t');
                case 'u' -> {
                    value.append((char) Integer.parseInt(text.substring(position, position + 4), 16));
                    position += 4;
                }
                default -> throw new IllegalArgumentException("Unknown escape");
            }
        }
    }

    private void expect(char c) {
        if (text.charAt(position++) != c) {
            throw new IllegalArgumentException("Expected " + c);
        }
    }

    private char peek() {
        return text.charAt(position);
    }

    private void skipSpace() {
        while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
            position++;
        }
    }
}
