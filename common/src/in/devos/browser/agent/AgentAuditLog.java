package in.devos.browser.agent;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Audit trail for every autonomous agent action and permission decision.
 * Redacts common secret patterns so credentials, API keys, and tokens are never recorded.
 */
public final class AgentAuditLog {
    private static final Pattern BEARER_SECRET = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{6,}");
    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
        "(?i)((?:api[_-]?key|token|secret|password|passwd|otp|authorization|cookie)\\s*[:=]\\s*)([^\\s,;\"'}]+)");
    private static final Pattern KNOWN_PREFIX_SECRET = Pattern.compile(
        "\\b(?:sk-[A-Za-z0-9_-]{12,}|AIza[A-Za-z0-9_-]{12,}|gh[pousr]_[A-Za-z0-9]{12,}|github_pat_[A-Za-z0-9_]{12,})\\b");

    public interface Sink {
        void onEntry(Entry entry);
    }

    public static final class Entry {
        public final long timestampMs;
        public final String tool;
        public final String risk;
        public final String decision;
        public final String detail;

        public Entry(long timestampMs, String tool, String risk, String decision, String detail) {
            this.timestampMs = timestampMs;
            this.tool = tool;
            this.risk = risk;
            this.decision = decision;
            this.detail = detail;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Sink sink;

    public AgentAuditLog(Sink sink) {
        this.sink = sink;
    }

    public synchronized void record(String tool, String risk, String decision, String detail) {
        String safeDetail = redactSecrets(detail == null ? "" : detail);
        if (safeDetail.length() > 500) safeDetail = safeDetail.substring(0, 500);
        Entry e = new Entry(System.currentTimeMillis(), tool, risk, decision, safeDetail);
        entries.add(e);
        if (sink != null) sink.onEntry(e);
    }

    public synchronized List<Entry> entries() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    public static String redactSecrets(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String out = BEARER_SECRET.matcher(raw).replaceAll("$1[REDACTED]");
        out = KEY_VALUE_SECRET.matcher(out).replaceAll("$1[REDACTED]");
        out = KNOWN_PREFIX_SECRET.matcher(out).replaceAll("[REDACTED]");
        return out;
    }
}
