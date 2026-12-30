package in.devos.browser.agent;

import java.util.*;

/**
 * Parses results returned by Android WebView evaluateJavascript(...) accurately.
 * Handles:
 * - Raw JSON objects: {"ok":true,"status":"executed","msg":"Clicked [1]"}
 * - Double-encoded JSON strings: "{\"ok\":true,\"status\":\"executed\",\"msg\":\"...\"}"
 * - null / undefined / malformed / trailing-garbage / unknown-status outputs
 *
 * Uses a strict zero-dependency JSON parser so spoofed substrings like {@code "ok":true}
 * inside {@code msg} can never forge success. Unknown/ambiguous/parse-error outcomes are
 * ALWAYS marked non-retryable so side-effecting clicks or form fills are never duplicated.
 */
public final class JsActionOutcome {
    public enum Kind {
        EXECUTED,
        BLOCKED,
        STALE,
        MISSING,
        FAILED,
        PARSE_ERROR
    }

    public final Kind kind;
    public final boolean ok;
    public final String message;

    public JsActionOutcome(Kind kind, boolean ok, String message) {
        this.kind = kind == null ? Kind.FAILED : kind;
        this.ok = ok;
        this.message = message == null ? "" : message;
    }

    public static JsActionOutcome parse(String rawFromEvaluateJs) {
        if (rawFromEvaluateJs == null) {
            return parseErr("WebView returned null callback result; action outcome unknown (not retried).");
        }
        String s = rawFromEvaluateJs.trim();
        if (s.isEmpty() || "null".equals(s) || "undefined".equals(s)) {
            return parseErr("WebView returned empty result; action outcome unknown (not retried).");
        }

        // Unwrap a single JSON-encoded string literal if evaluateJavascript returned a quoted JSON string
        String jsonObj = s;
        if (s.startsWith("\"")) {
            StrictJson outer = new StrictJson(s);
            Object decoded = outer.parseTopLevelValue();
            if (!outer.atEnd() || !(decoded instanceof String)) {
                return parseErr("Malformed encoded string result from WebView bridge; action outcome unknown (not retried).");
            }
            String inner = ((String) decoded).trim();
            if (!inner.startsWith("{")) {
                return parseErr("Unexpected string result from WebView bridge; action outcome unknown (not retried).");
            }
            jsonObj = inner;
        }

        if (!jsonObj.startsWith("{")) {
            return parseErr("Malformed JSON object from WebView bridge; action outcome unknown (not retried).");
        }
        StrictJson parser = new StrictJson(jsonObj);
        Object root = parser.parseTopLevelValue();
        if (!parser.atEnd() || !(root instanceof Map)) {
            return parseErr("Malformed JSON object or trailing data from WebView bridge; action outcome unknown (not retried).");
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) root;
        Object rawOk = map.get("ok");
        if (!(rawOk instanceof Boolean)) {
            return parseErr("Missing or non-boolean 'ok' field in WebView bridge result; action outcome unknown (not retried).");
        }
        boolean isOk = (Boolean) rawOk;

        Object rawMsg = map.get("msg");
        String msg = rawMsg instanceof String ? (String) rawMsg : "";

        Object rawStatus = map.get("status");
        if (rawStatus != null && !(rawStatus instanceof String)) {
            return parseErr("Non-string 'status' field in WebView bridge result; action outcome unknown (not retried).");
        }
        String statusStr = rawStatus == null ? "" : ((String) rawStatus).toLowerCase(Locale.ROOT).trim();

        Kind kind;
        switch (statusStr) {
            case "executed":
                if (!isOk) return parseErr("Contradictory result (ok=false with status=executed); action outcome unknown (not retried).");
                kind = Kind.EXECUTED;
                break;
            case "blocked":
                kind = Kind.BLOCKED;
                isOk = false;
                break;
            case "stale":
                kind = Kind.STALE;
                isOk = false;
                break;
            case "missing":
                kind = Kind.MISSING;
                isOk = false;
                break;
            case "failed":
                kind = Kind.FAILED;
                isOk = false;
                break;
            case "":
                if (isOk) {
                    kind = Kind.EXECUTED;
                } else {
                    String low = msg.toLowerCase(Locale.ROOT);
                    if (low.contains("blocked") || low.contains("sensitive")) kind = Kind.BLOCKED;
                    else if (low.contains("stale")) kind = Kind.STALE;
                    else if (low.contains("not found") || low.contains("missing")) kind = Kind.MISSING;
                    else kind = Kind.FAILED;
                }
                break;
            default:
                // Never treat unknown/ambiguous status strings (e.g. "partial", "unknown") as EXECUTED
                return parseErr("Unrecognized status '" + statusStr + "' from WebView bridge; action outcome unknown (not retried).");
        }

        if (msg.isEmpty()) {
            msg = isOk ? "Action executed." : "Action did not succeed (" + kind.name().toLowerCase(Locale.ROOT) + ").";
        }
        return new JsActionOutcome(kind, isOk, msg);
    }

    private static JsActionOutcome parseErr(String msg) {
        return new JsActionOutcome(Kind.PARSE_ERROR, false, msg);
    }

    /**
     * Converts to a structured ToolResult. Side-effect outcomes are always retryable=false.
     */
    public ToolResult toToolResult() {
        switch (kind) {
            case EXECUTED:
                return ToolResult.ok(message);
            case BLOCKED:
            case STALE:
                return ToolResult.denied(message);
            case MISSING:
            case FAILED:
                return ToolResult.error(message, false);
            case PARSE_ERROR:
            default:
                return ToolResult.outcomeUnknown(message, "", "");
        }
    }

    /** Minimal strict RFC-8259 JSON parser (bounded depth, rejects trailing data and unquoted keys). */
    private static final class StrictJson {
        private final String s;
        private int pos;
        private int depth;
        private boolean invalid;

        StrictJson(String s) {
            this.s = s;
        }

        Object parseTopLevelValue() {
            skipWs();
            Object v = parseValue();
            skipWs();
            return invalid ? null : v;
        }

        boolean atEnd() {
            skipWs();
            return !invalid && pos == s.length();
        }

        private Object parseValue() {
            if (invalid || pos >= s.length() || depth > 8) {
                invalid = true;
                return null;
            }
            char c = s.charAt(pos);
            if (c == '"') return parseString();
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
            invalid = true;
            return null;
        }

        private Map<String, Object> parseObject() {
            depth++;
            try {
                pos++; // '{'
                Map<String, Object> out = new LinkedHashMap<>();
                skipWs();
                if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    return out;
                }
                while (pos < s.length() && !invalid) {
                    skipWs();
                    if (pos >= s.length() || s.charAt(pos) != '"') {
                        invalid = true;
                        return null;
                    }
                    String key = parseString();
                    if (invalid || key == null) return null;
                    skipWs();
                    if (pos >= s.length() || s.charAt(pos) != ':') {
                        invalid = true;
                        return null;
                    }
                    pos++;
                    skipWs();
                    Object val = parseValue();
                    if (invalid) return null;
                    if (out.containsKey(key)) {
                        // Reject duplicate keys to prevent parser-differential spoofing
                        invalid = true;
                        return null;
                    }
                    out.put(key, val);
                    skipWs();
                    if (pos >= s.length()) {
                        invalid = true;
                        return null;
                    }
                    char sep = s.charAt(pos);
                    if (sep == ',') {
                        pos++;
                    } else if (sep == '}') {
                        pos++;
                        return out;
                    } else {
                        invalid = true;
                        return null;
                    }
                }
                invalid = true;
                return null;
            } finally {
                depth--;
            }
        }

        private List<Object> parseArray() {
            depth++;
            try {
                pos++; // '['
                List<Object> out = new ArrayList<>();
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    return out;
                }
                while (pos < s.length() && !invalid) {
                    skipWs();
                    out.add(parseValue());
                    if (invalid) return null;
                    skipWs();
                    if (pos >= s.length()) {
                        invalid = true;
                        return null;
                    }
                    char sep = s.charAt(pos);
                    if (sep == ',') {
                        pos++;
                    } else if (sep == ']') {
                        pos++;
                        return out;
                    } else {
                        invalid = true;
                        return null;
                    }
                }
                invalid = true;
                return null;
            } finally {
                depth--;
            }
        }

        private String parseString() {
            if (pos >= s.length() || s.charAt(pos) != '"') {
                invalid = true;
                return null;
            }
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) {
                    invalid = true;
                    return null;
                }
                if (c == '\\') {
                    if (pos >= s.length()) {
                        invalid = true;
                        return null;
                    }
                    char n = s.charAt(pos++);
                    switch (n) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            if (pos + 4 > s.length()) {
                                invalid = true;
                                return null;
                            }
                            try {
                                sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                                pos += 4;
                            } catch (NumberFormatException e) {
                                invalid = true;
                                return null;
                            }
                            break;
                        default:
                            invalid = true;
                            return null;
                    }
                } else {
                    sb.append(c);
                }
            }
            invalid = true;
            return null;
        }

        private Object parseNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            int digits = 0;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) { pos++; digits++; }
            if (digits == 0) { invalid = true; return null; }
            if (pos < s.length() && s.charAt(pos) == '.') {
                pos++;
                int frac = 0;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) { pos++; frac++; }
                if (frac == 0) { invalid = true; return null; }
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                int exp = 0;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) { pos++; exp++; }
                if (exp == 0) { invalid = true; return null; }
            }
            return s.substring(start, pos);
        }

        private void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }
    }
}
