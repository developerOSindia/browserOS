package in.devos.browser.extensions.api;

import java.util.*;

/**
 * Minimal, strict, bounded pure-Java JSON parser & serializer.
 * Zero Android dependencies so all extension modules are JVM unit-testable.
 */
public final class SimpleJson {
    private static final int MAX_LENGTH = 512 * 1024;
    private static final int MAX_DEPTH = 16;

    private final String src;
    private int pos;

    private SimpleJson(String src) {
        this.src = src;
    }

    public static Object parse(String json) {
        if (json == null) throw new IllegalArgumentException("JSON is null");
        if (json.length() > MAX_LENGTH) throw new IllegalArgumentException("JSON exceeds max size");
        SimpleJson p = new SimpleJson(json);
        p.skipWs();
        Object value = p.readValue(0);
        p.skipWs();
        if (p.pos != p.src.length()) {
            throw new IllegalArgumentException("Trailing content at position " + p.pos);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String json) {
        Object v = parse(json);
        if (!(v instanceof Map)) throw new IllegalArgumentException("Expected JSON object");
        return (Map<String, Object>) v;
    }

    private Object readValue(int depth) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("JSON nesting too deep");
        skipWs();
        if (pos >= src.length()) throw new IllegalArgumentException("Unexpected end of JSON");
        char c = src.charAt(pos);
        if (c == '{') return readObject(depth + 1);
        if (c == '[') return readArray(depth + 1);
        if (c == '"') return readString();
        if (c == 't') { expect("true"); return Boolean.TRUE; }
        if (c == 'f') { expect("false"); return Boolean.FALSE; }
        if (c == 'n') { expect("null"); return null; }
        if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
        throw new IllegalArgumentException("Unexpected char '" + c + "' at " + pos);
    }

    private Map<String, Object> readObject(int depth) {
        pos++; // '{'
        Map<String, Object> map = new LinkedHashMap<>();
        skipWs();
        if (pos < src.length() && src.charAt(pos) == '}') { pos++; return map; }
        while (true) {
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != '"') {
                throw new IllegalArgumentException("Expected object key at " + pos);
            }
            String key = readString();
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != ':') {
                throw new IllegalArgumentException("Expected ':' at " + pos);
            }
            pos++;
            Object val = readValue(depth);
            map.put(key, val);
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("Unterminated object");
            char next = src.charAt(pos++);
            if (next == '}') return map;
            if (next != ',') throw new IllegalArgumentException("Expected ',' or '}' at " + (pos - 1));
        }
    }

    private List<Object> readArray(int depth) {
        pos++; // '['
        List<Object> list = new ArrayList<>();
        skipWs();
        if (pos < src.length() && src.charAt(pos) == ']') { pos++; return list; }
        while (true) {
            list.add(readValue(depth));
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("Unterminated array");
            char next = src.charAt(pos++);
            if (next == ']') return list;
            if (next != ',') throw new IllegalArgumentException("Expected ',' or ']' at " + (pos - 1));
        }
    }

    private String readString() {
        pos++; // '"'
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c < 0x20) throw new IllegalArgumentException("Control char in string at " + (pos - 1));
            if (c == '\\') {
                if (pos >= src.length()) throw new IllegalArgumentException("Unterminated escape");
                char esc = src.charAt(pos++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > src.length()) throw new IllegalArgumentException("Short unicode escape");
                        String hex = src.substring(pos, pos + 4);
                        sb.append((char) Integer.parseInt(hex, 16));
                        pos += 4;
                        break;
                    default:
                        throw new IllegalArgumentException("Invalid escape \\" + esc);
                }
            } else {
                sb.append(c);
            }
        }
        throw new IllegalArgumentException("Unterminated string");
    }

    private Number readNumber() {
        int start = pos;
        if (src.charAt(pos) == '-') pos++;
        if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
            throw new IllegalArgumentException("Invalid number at " + start);
        }
        if (src.charAt(pos) == '0') {
            pos++;
        } else {
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        boolean isFloat = false;
        if (pos < src.length() && src.charAt(pos) == '.') {
            isFloat = true;
            pos++;
            if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                throw new IllegalArgumentException("Invalid fraction at " + pos);
            }
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            isFloat = true;
            pos++;
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                throw new IllegalArgumentException("Invalid exponent at " + pos);
            }
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        String token = src.substring(start, pos);
        return isFloat ? Double.parseDouble(token) : Long.parseLong(token);
    }

    private void expect(String literal) {
        if (!src.startsWith(literal, pos)) {
            throw new IllegalArgumentException("Expected " + literal + " at " + pos);
        }
        pos += literal.length();
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
            else break;
        }
    }

    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        writeValue(value, sb);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeValue(Object value, StringBuilder sb) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value.toString());
        } else if (value instanceof String) {
            writeString((String) value, sb);
        } else if (value instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(String.valueOf(e.getKey()), sb);
                sb.append(':');
                writeValue(e.getValue(), sb);
            }
            sb.append('}');
        } else if (value instanceof Collection) {
            sb.append('[');
            boolean first = true;
            for (Object item : (Collection<?>) value) {
                if (!first) sb.append(',');
                first = false;
                writeValue(item, sb);
            }
            sb.append(']');
        } else {
            writeString(String.valueOf(value), sb);
        }
    }

    public static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }

    public static String quoteJs(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        writeString(s, sb);
        return sb.toString();
    }
}
