package in.devos.browser.agent;

import java.util.*;

/**
 * Centralized Agent Inbox holding completed reports, website changes, price alerts,
 * failed tasks, pending approvals, scheduled briefings, and download notices.
 */
public final class AgentInbox {

    public enum Category {
        REPORT, WEBSITE_CHANGE, PRICE_ALERT, FAILED_TASK,
        PENDING_APPROVAL, BRIEFING, DOWNLOAD, AUTOMATION,
        WORKFLOW_SIMULATION, UNSUPPORTED_TASK
    }

    public static final class Item {
        public final String id;
        public final Category category;
        public final String title;
        public final String body;
        public final String sourceUrl;
        public final long timestampMs;
        public boolean read;
        public boolean archived;

        public Item(String id, Category category, String title, String body, String sourceUrl, long timestampMs) {
            this.id = id;
            this.category = category;
            this.title = title == null ? "" : title;
            this.body = body == null ? "" : body;
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
            this.timestampMs = timestampMs;
        }
    }

    private static final int MAX_ITEMS = 250;
    private final List<Item> items = new ArrayList<>();
    private final java.util.concurrent.atomic.AtomicLong seq = new java.util.concurrent.atomic.AtomicLong(0);

    public synchronized Item add(Category category, String title, String body, String sourceUrl, long nowMs) {
        String id = "inbox-" + nowMs + "-" + seq.incrementAndGet();
        Item item = new Item(id, category, title, body, sourceUrl, nowMs);
        items.add(0, item);
        while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
        return item;
    }

    public synchronized boolean markRead(String id) {
        for (Item it : items) {
            if (it.id.equals(id)) {
                it.read = true;
                return true;
            }
        }
        return false;
    }

    public synchronized boolean archive(String id) {
        for (Item it : items) {
            if (it.id.equals(id)) {
                it.archived = true;
                it.read = true;
                return true;
            }
        }
        return false;
    }

    public synchronized int unreadCount() {
        int n = 0;
        for (Item it : items) {
            if (!it.read && !it.archived) n++;
        }
        return n;
    }

    public synchronized List<Item> list(Category categoryFilter, String query, boolean includeArchived) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Item> out = new ArrayList<>();
        for (Item it : items) {
            if (!includeArchived && it.archived) continue;
            if (categoryFilter != null && it.category != categoryFilter) continue;
            if (!q.isEmpty() && !it.title.toLowerCase(Locale.ROOT).contains(q)
                    && !it.body.toLowerCase(Locale.ROOT).contains(q)) continue;
            out.add(it);
        }
        return out;
    }

    public synchronized void clear() {
        items.clear();
    }
}
