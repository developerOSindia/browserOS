package org.json;

/** Minimal JSON parser for the JVM test doubles. */
final class JsonParser {
    private final String source;
    private int pos;
    JsonParser(String source) { this.source = source == null ? "" : source; }
    Object parse() throws JSONException {
        Object value = value();
        space();
        if (pos != source.length()) throw error();
        return value;
    }
    private void space() { while (pos < source.length() && Character.isWhitespace(source.charAt(pos))) pos++; }
    private JSONException error() { return new JSONException("Invalid JSON at " + pos); }
    private boolean take(char c) { space(); if (pos < source.length() && source.charAt(pos) == c) { pos++; return true; } return false; }
    private Object value() throws JSONException {
        space();
        if (pos >= source.length()) throw error();
        char c = source.charAt(pos);
        if (c == '"') return string();
        if (c == '{') {
            pos++; JSONObject obj = new JSONObject();
            if (take('}')) return obj;
            do { space(); String key = string(); if (!take(':')) throw error(); obj.put(key, value()); } while (take(','));
            if (!take('}')) throw error(); return obj;
        }
        if (c == '[') {
            pos++; JSONArray arr = new JSONArray();
            if (take(']')) return arr;
            do { arr.put(value()); } while (take(','));
            if (!take(']')) throw error(); return arr;
        }
        if (source.startsWith("true", pos)) { pos += 4; return true; }
        if (source.startsWith("false", pos)) { pos += 5; return false; }
        if (source.startsWith("null", pos)) { pos += 4; return null; }
        int start = pos;
        while (pos < source.length() && "-+0123456789.eE".indexOf(source.charAt(pos)) >= 0) pos++;
        if (start == pos) throw error();
        try { String n = source.substring(start, pos); return n.indexOf('.') >= 0 || n.indexOf('e') >= 0 || n.indexOf('E') >= 0 ? Double.valueOf(n) : Long.valueOf(n); }
        catch (NumberFormatException ex) { throw error(); }
    }
    private String string() throws JSONException {
        if (!take('"')) throw error(); StringBuilder s = new StringBuilder();
        while (pos < source.length()) {
            char c = source.charAt(pos++);
            if (c == '"') return s.toString();
            if (c == '\\') {
                if (pos >= source.length()) throw error(); c = source.charAt(pos++);
                switch (c) {
                    case '"': case '\\': case '/': break;
                    case 'b': c = '\b'; break; case 'f': c = '\f'; break;
                    case 'n': c = '\n'; break; case 'r': c = '\r'; break; case 't': c = '\t'; break;
                    case 'u':
                        if (pos + 4 > source.length()) throw error();
                        try { c = (char) Integer.parseInt(source.substring(pos, pos + 4), 16); }
                        catch (NumberFormatException ex) { throw error(); }
                        pos += 4; break;
                    default: throw error();
                }
            } else if (c < 0x20) throw error();
            s.append(c);
        }
        throw error();
    }
}
