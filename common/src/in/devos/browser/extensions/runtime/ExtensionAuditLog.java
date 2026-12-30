package in.devos.browser.extensions.runtime;

import java.util.*;

/**
 * Audit trail for extension installs, enables/disables, permission grants/revocations,
 * updates, rollbacks, rejections, and agent tool invocations.
 */
public final class ExtensionAuditLog {
    public static final class Entry {
        public final long timestampMs;
        public final String extensionId;
        public final String event;
        public final String detail;

        public Entry(long timestampMs, String extensionId, String event, String detail) {
            this.timestampMs = timestampMs;
            this.extensionId = extensionId == null ? "" : extensionId;
            this.event = event == null ? "" : event;
            this.detail = detail == null ? "" : detail;
        }
    }

    private static final int MAX_ENTRIES = 200;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();

    public synchronized void record(String extensionId, String event, String detail) {
        entries.addFirst(new Entry(System.currentTimeMillis(), extensionId, event, detail));
        while (entries.size() > MAX_ENTRIES) entries.removeLast();
    }

    public synchronized List<Entry> list() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }
}
