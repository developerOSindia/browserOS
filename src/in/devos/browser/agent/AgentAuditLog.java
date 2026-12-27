package in.devos.browser.agent;

import java.util.*;

/**
 * Audit trail for every autonomous agent action and permission decision.
 */
public final class AgentAuditLog {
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
        Entry e = new Entry(System.currentTimeMillis(), tool, risk, decision, detail == null ? "" : detail);
        entries.add(e);
        if (sink != null) sink.onEntry(e);
    }

    public synchronized List<Entry> entries() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }
}
