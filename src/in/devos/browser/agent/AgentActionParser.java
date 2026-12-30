package in.devos.browser.agent;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tolerant action parser, sensitive-field guard, and deterministic offline planner
 * tuned for small on-device open-source models (0.5B-4B GGUF).
 * Zero Android or org.json dependencies so it runs cleanly inside pure-JVM unit tests.
 */
public final class AgentActionParser {
    private static final Pattern JSON_FENCE = Pattern.compile(
        "```(?:json)?\\s*(\\{.*?\\})\\s*```", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern THINK_TAG = Pattern.compile(
        "<think>.*?</think>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static final List<String> SENSITIVE_FIELD_TOKENS = Arrays.asList(
        "password", "passwd", "passcode", "pwd", "otp", "totp", "2fa", "mfa",
        "cvv", "cvc", "cc-", "cc_", "cardnumber", "card-number", "card_number",
        "creditcard", "debitcard", "expiry", "exp-date", "ssn", "aadhaar",
        "aadhar", "pan_no", "panno", "secret", "apikey", "api_key", "token",
        "auth", "iban", "routing", "accountnumber", "account_number", "bank"
    );

    private AgentActionParser() {}

    /**
     * Parses a raw LLM reply into either a tool call or a final answer.
     * Handles reasoning tags ({@code <think>...</think>}), markdown JSON fences,
     * alternate keys ({@code action}/{@code tool}, {@code answer}/{@code final_answer}),
     * and falls back gracefully to a direct answer if the model replies in prose.
     */
    public static AgentAction parse(String raw) {
        if (raw == null) return AgentAction.finish("", "Empty model response");
        String cleaned = THINK_TAG.matcher(raw).replaceAll("").trim();
        if (cleaned.isEmpty()) cleaned = raw.trim();
        if (cleaned.isEmpty()) return AgentAction.finish("", "Empty model response");

        String candidate = extractJsonCandidate(cleaned);
        if (candidate != null) {
            try {
                Map<String, Object> obj = new MiniJson(candidate).parseObject();
                if (obj != null) {
                    if (asBool(obj.get("complete")) || asBool(obj.get("done"))) {
                        String ans = firstNonEmpty(
                            asString(obj.get("answer")),
                            asString(obj.get("final_answer")),
                            asString(obj.get("summary")),
                            asString(obj.get("content"))
                        );
                        if (ans.isEmpty()) ans = cleaned;
                        return AgentAction.finish(ans, asStringOr(obj.get("thought"), "Done"));
                    }
                    String tool = firstNonEmpty(
                        asString(obj.get("action")),
                        asString(obj.get("tool")),
                        asString(obj.get("name"))
                    ).trim();
                    if (!tool.isEmpty()) {
                        Map<String, String> args = new LinkedHashMap<>();
                        Object rawArgs = obj.get("args");
                        if (!(rawArgs instanceof Map)) rawArgs = obj.get("arguments");
                        if (!(rawArgs instanceof Map)) rawArgs = obj.get("params");
                        if (rawArgs instanceof Map) {
                            for (Map.Entry<?, ?> e : ((Map<?, ?>) rawArgs).entrySet()) {
                                if (e.getKey() != null) {
                                    args.put(String.valueOf(e.getKey()), asString(e.getValue()));
                                }
                            }
                        }
                        return AgentAction.call(tool, args, asString(obj.get("thought")));
                    }
                    String proseAns = firstNonEmpty(
                        asString(obj.get("answer")),
                        asString(obj.get("final_answer")),
                        asString(obj.get("response"))
                    );
                    if (!proseAns.isEmpty()) {
                        return AgentAction.finish(proseAns, asStringOr(obj.get("thought"), "Direct answer"));
                    }
                }
            } catch (Exception ignored) {
                // Fall through to plain prose completion below
            }
        }
        return AgentAction.finish(cleaned, "Direct answer");
    }

    /**
     * Strips {@code <think>...</think>} blocks from streamed display text while keeping visible prose.
     */
    public static String stripThinkTags(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String out = THINK_TAG.matcher(raw).replaceAll("");
        int openIdx = out.toLowerCase(Locale.ROOT).indexOf("<think>");
        if (openIdx >= 0) {
            out = out.substring(0, openIdx);
        }
        return out.trim();
    }

    /**
     * Guards form-filling tools from ever touching passwords, OTPs, payment cards, or IDs.
     */
    public static boolean isSensitiveFormField(String fieldName) {
        if (fieldName == null) return true;
        String norm = fieldName.toLowerCase(Locale.ROOT).trim();
        if (norm.isEmpty()) return true;
        for (String tok : SENSITIVE_FIELD_TOKENS) {
            if (norm.contains(tok)) return true;
        }
        if (norm.equals("pin") || norm.matches(".*\\bpin\\b.*") || norm.contains("mpin")) return true;
        return false;
    }

    /**
     * Deterministic smart planner when no cloud API key or local GGUF model is loaded.
     * Picks real native browser tools based on user intent rather than a rigid single path.
     */
    public static AgentAction chooseOfflineAction(
            String goal,
            String currentUrl,
            int openTabCount,
            int turn,
            AgentMemory memory
    ) {
        String g = goal == null ? "" : goal.toLowerCase(Locale.ROOT);
        boolean hasPage = currentUrl != null && currentUrl.startsWith("https://");

        if (turn == 0) {
            if (containsAny(g, "download", "downloads", "queue", "saving")) {
                return AgentAction.call("get_download_status", Collections.emptyMap(), "Check download queue");
            }
            if (containsAny(g, "file", "files", "offline", "library", "saved")) {
                String q = extractKeywordAfter(goal, "for", "about", "named");
                Map<String, String> args = new LinkedHashMap<>();
                args.put("query", q);
                return AgentAction.call("search_local_files", args, "Search saved files");
            }
            if (containsAny(g, "compare", "all tabs", "open tabs", "across tabs", "tabs") && openTabCount > 0) {
                return AgentAction.call("list_tabs", Collections.emptyMap(), "Inspect open tabs");
            }
            if (hasPage && containsAny(g, "link", "links", "urls", "sources")) {
                return AgentAction.call("extract_links", Collections.emptyMap(), "Extract HTTPS links from page");
            }
            if (hasPage && containsAny(g, "table", "tables", "price", "spec", "rows", "data")) {
                return AgentAction.call("extract_table", Collections.emptyMap(), "Extract structured tables");
            }
            if (hasPage && containsAny(g, "read", "summar", "page", "article", "this", "job", "explain", "key")) {
                return AgentAction.call("read_page", Collections.emptyMap(), "Read current page");
            }
            if (containsAny(g, "search", "find", "look up", "research", "what is", "best", "how to")) {
                Map<String, String> args = new LinkedHashMap<>();
                args.put("query", goal == null ? "" : goal.trim());
                return AgentAction.call("search_web", args, "Search web for goal");
            }
            if (hasPage) {
                return AgentAction.call("read_page", Collections.emptyMap(), "Read current page");
            }
            Map<String, String> args = new LinkedHashMap<>();
            args.put("query", goal == null ? "" : goal.trim());
            return AgentAction.call("search_web", args, "Search web for goal");
        }

        if (turn == 1) {
            if (memory != null && memory.visitedUrls().isEmpty() && !memory.stepHistory().isEmpty()) {
                String last = memory.stepHistory().get(memory.stepHistory().size() - 1);
                if (last.startsWith("search_web(") && hasPage) {
                    return AgentAction.call("read_page", Collections.emptyMap(), "Read loaded search results");
                }
            }
            if (hasPage && containsAny(g, "compare", "tabs") && openTabCount > 0) {
                return AgentAction.call("compare_pages", Collections.emptyMap(), "Compare open tabs and citations");
            }
            if (hasPage && containsAny(g, "summar", "report", "job", "research")) {
                return AgentAction.call("summarize_content", Collections.emptyMap(), "Summarize collected text");
            }
        }

        StringBuilder summary = new StringBuilder();
        summary.append("## Offline Agent Result\n\n");
        if (memory != null && !memory.stepHistory().isEmpty()) {
            for (String line : memory.stepHistory()) {
                String clean = line.replace('\n', ' ').trim();
                int paren = clean.indexOf('(');
                int arrow = clean.indexOf(" -> ");
                if (paren > 0 && arrow > paren) {
                    String toolLabel = clean.substring(0, paren).replace('_', ' ').trim();
                    if (!toolLabel.isEmpty()) {
                        toolLabel = Character.toUpperCase(toolLabel.charAt(0)) + toolLabel.substring(1);
                    }
                    String outcome = clean.substring(arrow + 4).trim();
                    summary.append("- **").append(toolLabel).append("**: ").append(outcome).append('\n');
                } else {
                    summary.append("- ").append(clean).append('\n');
                }
            }
        } else {
            summary.append("Completed local pass for **").append(goal == null ? "" : goal.trim()).append("**.");
        }
        summary.append("\nLoad an open-source model (Qwen3 / Qwen2.5 / Llama 3.2) or connect a BYO API key for full reasoning.");
        return AgentAction.finish(summary.toString(), "Finished offline pass");
    }

    /**
     * Multi-source read-only research planner for deterministic offline execution:
     * searches (if needed), extracts public HTTPS links, visits up to {@code targetSources}
     * distinct source hosts via {@code open_url -> read_page}, and produces a truthful
     * cited report disclosing insufficient or conflicting evidence without inventing citations.
     */
    public static AgentAction chooseOfflineResearchAction(
            String goal,
            String currentUrl,
            int targetSources,
            int turn,
            AgentMemory memory
    ) {
        int needed = Math.max(1, targetSources);
        boolean hasPage = currentUrl != null && in.devos.browser.privacy.PrivacyEngine.isPublicHttpsUrl(currentUrl);
        Set<String> citedHosts = memory == null ? Collections.emptySet() : memory.distinctSourceHosts();
        if (citedHosts.size() >= needed) {
            return AgentAction.finish(memory.formatEvidenceReport(goal, needed), "Collected " + citedHosts.size() + " distinct sources");
        }
        String cleanGoal = goal == null ? "" : goal.trim();
        if (turn == 0 && !hasPage) {
            Map<String, String> args = new LinkedHashMap<>();
            args.put("query", cleanGoal);
            return AgentAction.call("search_web", args, "Search public sources");
        }
        boolean extracted = false;
        boolean cameFromSearch = false;
        List<String> candidateUrls = new ArrayList<>();
        if (memory != null) {
            List<String> hist = memory.stepHistory();
            if (!hist.isEmpty() && hist.get(hist.size() - 1).startsWith("search_web(")) {
                cameFromSearch = true;
            }
            for (String line : hist) {
                if (line.startsWith("extract_links(")) extracted = true;
                Matcher um = Pattern.compile("https://[^\\s\"')\\]>]+").matcher(line);
                while (um.find()) {
                    String u = um.group();
                    if (in.devos.browser.privacy.PrivacyEngine.isPublicHttpsUrl(u)) {
                        candidateUrls.add(u);
                    }
                }
            }
        }
        // Prefer extracting destination links from a search-results page before citing it as a source.
        if (hasPage && cameFromSearch && !extracted) {
            return AgentAction.call("extract_links", Collections.emptyMap(), "Discover distinct public source links");
        }
        if (hasPage && !extracted) {
            return AgentAction.call("extract_links", Collections.emptyMap(), "Discover additional public source links");
        }
        AgentAction readAction = AgentAction.call("read_page", Collections.emptyMap(), "Read source page for evidence");
        boolean readAttempted = memory != null && memory.countFor(readAction, currentUrl) > 0;
        if (hasPage && !readAttempted && (memory == null || (!hasCitationForUrl(memory, currentUrl) && !isLikelySearchResultsUrl(currentUrl)))) {
            return AgentAction.call("read_page", Collections.emptyMap(), "Read source page for evidence");
        }
        Set<String> attemptedUrls = new HashSet<>(memory == null ? Collections.emptyList() : memory.visitedUrls());
        if (memory != null) {
            for (String line : memory.stepHistory()) {
                if (line.startsWith("open_url(")) {
                    int idx = line.indexOf("url=");
                    if (idx >= 0) {
                        int end = line.indexOf('}', idx);
                        if (end < 0) end = line.indexOf(',', idx);
                        if (end > idx + 4) {
                            attemptedUrls.add(line.substring(idx + 4, end).trim());
                        }
                    }
                }
            }
        }
        for (String cand : candidateUrls) {
            String h = in.devos.browser.privacy.PrivacyEngine.hostOf(cand);
            if (!h.isEmpty() && !citedHosts.contains(h) && !attemptedUrls.contains(cand)) {
                Map<String, String> args = new LinkedHashMap<>();
                args.put("url", cand);
                return AgentAction.call("open_url", args, "Open next distinct public source (" + h + ")");
            }
        }
        // Fallback: if no non-search links were available, still read the current page so we never return empty unnecessarily.
        if (hasPage && !readAttempted && (memory == null || !hasCitationForUrl(memory, currentUrl))) {
            return AgentAction.call("read_page", Collections.emptyMap(), "Read current page for evidence");
        }
        String report = memory == null
            ? "Insufficient evidence: no verified public sources could be read."
            : memory.formatEvidenceReport(goal, needed);
        return AgentAction.finish(report, "Finished read-only research pass");
    }

    private static boolean isLikelySearchResultsUrl(String url) {
        if (url == null) return false;
        String low = url.toLowerCase(Locale.ROOT);
        return low.contains("duckduckgo.com/?q=") || low.contains("search.brave.com/search")
            || low.contains("startpage.com/") || low.contains("google.com/search")
            || low.contains("/search?q=") || low.contains("search.example/?q=");
    }

    private static boolean hasCitationForUrl(AgentMemory memory, String url) {
        if (url == null || url.isEmpty()) return false;
        for (AgentMemory.Citation c : memory.citations()) {
            if (url.equals(c.url)) return true;
        }
        return false;
    }

    private static String extractJsonCandidate(String text) {
        Matcher m = JSON_FENCE.matcher(text);
        if (m.find()) return m.group(1).trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1).trim();
        }
        return null;
    }

    private static boolean asBool(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return "true".equalsIgnoreCase(((String) v).trim());
        return false;
    }

    private static String asString(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String asStringOr(Object v, String fallback) {
        String s = asString(v);
        return s.isEmpty() ? fallback : s;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.trim().isEmpty()) return v;
        }
        return "";
    }

    private static boolean containsAny(String hay, String... needles) {
        for (String n : needles) {
            if (hay.contains(n)) return true;
        }
        return false;
    }

    private static String extractKeywordAfter(String raw, String... markers) {
        if (raw == null) return "";
        String lower = raw.toLowerCase(Locale.ROOT);
        for (String m : markers) {
            int idx = lower.indexOf(" " + m + " ");
            if (idx >= 0) {
                return raw.substring(idx + m.length() + 2).trim();
            }
        }
        return "";
    }

    /** Minimal bounded recursive-descent JSON parser for pure-JVM agent action parsing. */
    private static final class MiniJson {
        private final String s;
        private int pos;
        private int depth;

        MiniJson(String s) {
            this.s = s;
        }

        Map<String, Object> parseObject() {
            if (++depth > 16) return null;
            try {
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != '{') return null;
                pos++;
                Map<String, Object> out = new LinkedHashMap<>();
                skipWs();
                if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    return out;
                }
                while (pos < s.length()) {
                    skipWs();
                    if (pos < s.length() && s.charAt(pos) == '}') {
                        pos++;
                        return out; // tolerates trailing comma from small LLMs
                    }
                    String key = parseString();
                    if (key == null) return null;
                    skipWs();
                    if (pos >= s.length() || s.charAt(pos) != ':') return null;
                    pos++;
                    Object val = parseValue();
                    out.put(key, val);
                    skipWs();
                    if (pos >= s.length()) return out;
                    char sep = s.charAt(pos);
                    if (sep == ',') {
                        pos++;
                    } else if (sep == '}') {
                        pos++;
                        return out;
                    } else {
                        return null;
                    }
                }
                return null;
            } finally {
                depth--;
            }
        }

        private Object parseValue() {
            skipWs();
            if (pos >= s.length()) return null;
            char c = s.charAt(pos);
            if (c == '"') return parseString();
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            int start = pos;
            while (pos < s.length()) {
                char ch = s.charAt(pos);
                if (ch == ',' || ch == '}' || ch == ']' || Character.isWhitespace(ch)) break;
                pos++;
            }
            return s.substring(start, pos);
        }

        private List<Object> parseArray() {
            if (++depth > 16) return Collections.emptyList();
            try {
                pos++; // '['
                List<Object> list = new ArrayList<>();
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    return list;
                }
                while (pos < s.length()) {
                    list.add(parseValue());
                    skipWs();
                    if (pos >= s.length()) break;
                    char sep = s.charAt(pos);
                    if (sep == ',') pos++;
                    else if (sep == ']') { pos++; break; }
                    else break;
                }
                return list;
            } finally {
                depth--;
            }
        }

        private String parseString() {
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != '"') return null;
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\' && pos < s.length()) {
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            if (pos + 4 <= s.length()) {
                                try {
                                    sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                                    pos += 4;
                                } catch (NumberFormatException ignored) {}
                            }
                            break;
                        default: sb.append(esc); break;
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }
    }
}
