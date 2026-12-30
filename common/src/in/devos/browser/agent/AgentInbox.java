package in.devos.browser.agent;

import in.devos.browser.privacy.ZeroHistoryCoordinator;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Centralized Agent Inbox holding completed reports, website changes, price alerts,
 * failed tasks, pending approvals, scheduled briefings, and download notices.
 * Supports an optional persistence sink (backed by SQLite in non-private, non-zero-history mode).
 *
 * <p>Lock order: {@link ZeroHistoryCoordinator#SHARED} -&gt; {@code AgentInbox} monitor.
 * Never acquire {@link ZeroHistoryCoordinator#SHARED} while holding {@code synchronized(this)}.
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
            this(id, category, title, body, sourceUrl, timestampMs, false, false);
        }

        public Item(String id, Category category, String title, String body, String sourceUrl,
                    long timestampMs, boolean read, boolean archived) {
            this.id = id;
            this.category = category;
            this.title = title == null ? "" : title;
            this.body = body == null ? "" : body;
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
            this.timestampMs = timestampMs;
            this.read = read;
            this.archived = archived;
        }
    }

    public interface Persistence {
        void onUpsert(Item item);
        void onClear();

        /**
         * Persists {@code item} only if {@code expectedEpoch} still matches {@link #currentClearEpoch()}
         * inside {@link ZeroHistoryCoordinator#SHARED}. Implementations backed by shared storage
         * should validate both privacy policy and {@code expectedEpoch} inside {@code SHARED}.
         */
        default void onUpsert(Item item, long expectedEpoch) {
            onUpsert(item);
        }

        /**
         * Clears backing storage only if {@code expectedEpoch} still matches
         * {@link #currentClearEpoch()} inside {@link ZeroHistoryCoordinator#SHARED}.
         */
        default void onClear(long expectedEpoch) {
            onClear();
        }
    }

    private static final int MAX_ITEMS = 250;
    private final List<Item> items = new ArrayList<>();
    private final AtomicLong seq = new AtomicLong(0);
    private final AtomicLong clearEpoch = new AtomicLong(0);
    private volatile Persistence persistence;

    public void setPersistence(Persistence persistence) {
        this.persistence = persistence;
    }

    /** Returns the current clear/wipe epoch (bumped on every {@link #clear()} or {@link #clearMemoryOnly()}). */
    public long currentClearEpoch() {
        return clearEpoch.get();
    }

    /** Lock-free epoch check safe to invoke while holding {@link ZeroHistoryCoordinator#SHARED}. */
    public boolean isClearEpochCurrent(long expectedEpoch) {
        return clearEpoch.get() == expectedEpoch;
    }

    public synchronized void loadExisting(List<Item> existing) {
        if (existing == null || existing.isEmpty()) return;
        Set<String> seen = new HashSet<>();
        for (Item it : items) seen.add(it.id);
        for (Item it : existing) {
            if (it != null && !seen.contains(it.id)) {
                items.add(it);
                seen.add(it.id);
            }
        }
        items.sort((a, b) -> Long.compare(b.timestampMs, a.timestampMs));
        while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
    }

    public Item add(Category category, String title, String body, String sourceUrl, long nowMs) {
        final Item item;
        final Item snapshot;
        final Persistence p;
        final long epoch;
        synchronized (this) {
            String id = "inbox-" + nowMs + "-" + seq.incrementAndGet();
            item = new Item(id, category, title, body, sourceUrl, nowMs);
            items.add(0, item);
            while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
            snapshot = copyOf(item);
            p = persistence;
            epoch = clearEpoch.get();
        }
        persistUpsert(p, snapshot, epoch);
        return item;
    }

    public boolean markRead(String id) {
        final Item snapshot;
        final Persistence p;
        final long epoch;
        synchronized (this) {
            Item found = null;
            for (Item it : items) {
                if (it.id.equals(id)) {
                    it.read = true;
                    found = it;
                    break;
                }
            }
            if (found == null) return false;
            snapshot = copyOf(found);
            p = persistence;
            epoch = clearEpoch.get();
        }
        persistUpsert(p, snapshot, epoch);
        return true;
    }

    public boolean archive(String id) {
        final Item snapshot;
        final Persistence p;
        final long epoch;
        synchronized (this) {
            Item found = null;
            for (Item it : items) {
                if (it.id.equals(id)) {
                    it.archived = true;
                    it.read = true;
                    found = it;
                    break;
                }
            }
            if (found == null) return false;
            snapshot = copyOf(found);
            p = persistence;
            epoch = clearEpoch.get();
        }
        persistUpsert(p, snapshot, epoch);
        return true;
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

    /** Clears only in-memory items and detaches no caller lock (safe while holding ZeroHistoryCoordinator.SHARED). */
    public synchronized void clearMemoryOnly() {
        clearEpoch.incrementAndGet();
        items.clear();
    }

    public void clear() {
        final Persistence p;
        final long epoch;
        synchronized (this) {
            epoch = clearEpoch.incrementAndGet();
            items.clear();
            p = persistence;
        }
        if (p != null) {
            ZeroHistoryCoordinator.SHARED.runExclusive(() -> {
                if (isClearEpochCurrent(epoch)) {
                    try { p.onClear(epoch); } catch (Exception ignored) {}
                }
            });
        }
    }

    private void persistUpsert(Persistence p, Item snapshot, long epoch) {
        if (p == null) return;
        // Validate epoch and persist atomically under ZeroHistoryCoordinator.SHARED (strictly
        // OUTSIDE synchronized(this)) so SHARED -> AgentInbox and AgentInbox -> SHARED can never
        // deadlock, while closing manual wipeAllHistoryNow() (Zero History OFF) and rapid
        // ON->OFF toggle TOCTOU races even for legacy 1-arg Persistence sinks.
        ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            () -> isClearEpochCurrent(epoch),
            () -> {
                try { p.onUpsert(snapshot, epoch); } catch (Exception ignored) {}
            }
        );
    }

    private static Item copyOf(Item it) {
        return new Item(it.id, it.category, it.title, it.body, it.sourceUrl, it.timestampMs, it.read, it.archived);
    }
}
