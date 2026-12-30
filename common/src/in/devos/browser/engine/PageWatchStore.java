package in.devos.browser.engine;

import in.devos.browser.privacy.PrivacyEngine;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Pure-Java Page Watch model, stable job-slot allocator, generation-checked concurrent
 * coordinator, daily rate-limit enforcer, and observation-based change detector.
 *
 * Truthfulness rules:
 * - Never labels a watch ACTIVE when JobScheduler failed or Zero History blocked scheduling.
 * - Never reports WEBSITE_CHANGE on an initial baseline check or unchanged title.
 * - Enforces MAX_DAILY_CHECKS at runtime, not just as a UI label.
 * - Prevents background checks from resurrecting deleted/disabled watches or writing after
 *   Zero History is enabled (via WatchCoordinator lock + generation re-check).
 */
public final class PageWatchStore {
    public static final int MIN_INTERVAL_MINUTES = 60; // aligns cleanly with MAX_DAILY_CHECKS = 24
    public static final int MAX_DAILY_CHECKS = 24;

    public enum ScheduleState {
        ACTIVE,
        DISABLED,
        PAUSED_NO_CONSENT,
        UNSCHEDULED_ZERO_HISTORY,
        SCHEDULE_FAILED,
        UNSUPPORTED_URL
    }

    public enum CheckOutcome {
        INITIAL_BASELINE,
        UNCHANGED,
        CHANGED,
        FAILED,
        UNSUPPORTED,
        BLOCKED,
        DAILY_LIMIT_REACHED
    }

    public static final class Watch {
        public final String id;
        public final int jobSlot;
        public final String label;
        public final String url;
        public final int intervalMinutes;
        public final boolean enabled;
        public final boolean consentGranted;
        public final ScheduleState scheduleState;
        public final String lastTitle;
        public final long lastCheckedMs;
        public final String lastDayKey;
        public final int checksToday;
        public final String lastOutcome;
        public final long configGeneration;

        public Watch(String id, int jobSlot, String label, String url, int intervalMinutes,
                     boolean enabled, boolean consentGranted, ScheduleState scheduleState,
                     String lastTitle, long lastCheckedMs, String lastDayKey,
                     int checksToday, String lastOutcome) {
            this(id, jobSlot, label, url, intervalMinutes, enabled, consentGranted, scheduleState,
                lastTitle, lastCheckedMs, lastDayKey, checksToday, lastOutcome, 1L);
        }

        public Watch(String id, int jobSlot, String label, String url, int intervalMinutes,
                     boolean enabled, boolean consentGranted, ScheduleState scheduleState,
                     String lastTitle, long lastCheckedMs, String lastDayKey,
                     int checksToday, String lastOutcome, long configGeneration) {
            this.id = id == null ? "" : id.trim();
            this.jobSlot = Math.max(1, jobSlot);
            this.label = label == null ? "" : label.trim();
            this.url = url == null ? "" : url.trim();
            this.intervalMinutes = clampInterval(intervalMinutes);
            this.enabled = enabled;
            this.consentGranted = consentGranted;
            this.scheduleState = scheduleState == null ? ScheduleState.DISABLED : scheduleState;
            this.lastTitle = lastTitle == null ? "" : lastTitle.trim();
            this.lastCheckedMs = lastCheckedMs;
            this.lastDayKey = lastDayKey == null ? "" : lastDayKey.trim();
            this.checksToday = Math.max(0, checksToday);
            this.lastOutcome = lastOutcome == null ? "" : lastOutcome.trim();
            this.configGeneration = Math.max(1L, configGeneration);
        }

        public int maxChecksPerDay() {
            return Math.min(MAX_DAILY_CHECKS, Math.max(1, 1440 / intervalMinutes));
        }

        public boolean canRunCheck(String todayKey) {
            if (!enabled || !consentGranted || !PrivacyEngine.isPublicHttpsUrl(url)) return false;
            if (!todayKey.equals(lastDayKey)) return true;
            return checksToday < maxChecksPerDay();
        }

        public Watch withScheduleState(ScheduleState state) {
            return new Watch(id, jobSlot, label, url, intervalMinutes, enabled, consentGranted,
                state, lastTitle, lastCheckedMs, lastDayKey, checksToday, lastOutcome, configGeneration);
        }

        public Watch withEnabled(boolean nextEnabled, ScheduleState state) {
            return new Watch(id, jobSlot, label, url, intervalMinutes, nextEnabled, consentGranted,
                state, lastTitle, lastCheckedMs, lastDayKey, checksToday, lastOutcome, configGeneration + 1L);
        }

        public Watch withConsent(boolean nextConsent, ScheduleState state) {
            return new Watch(id, jobSlot, label, url, intervalMinutes, enabled, nextConsent,
                state, lastTitle, lastCheckedMs, lastDayKey, checksToday, lastOutcome, configGeneration + 1L);
        }

        public Watch withSlotAndGeneration(int slot, long nextGeneration) {
            return new Watch(id, slot, label, url, intervalMinutes, enabled, consentGranted,
                scheduleState, lastTitle, lastCheckedMs, lastDayKey, checksToday, lastOutcome, nextGeneration);
        }

        public String statusLabel() {
            if (!PrivacyEngine.isPublicHttpsUrl(url)) return "UNSUPPORTED (public HTTPS required)";
            if (!consentGranted) return "PAUSED (explicit consent required)";
            if (!enabled) return "DISABLED (job cancelled)";
            switch (scheduleState) {
                case ACTIVE:
                    return "ACTIVE (read-only title check every " + intervalMinutes + "m · max " + maxChecksPerDay() + "/day)";
                case UNSCHEDULED_ZERO_HISTORY:
                    return "NOT SCHEDULED (Zero History blocks background checks and reminders)";
                case SCHEDULE_FAILED:
                    return "SCHEDULE FAILED (Android did not schedule this job)";
                case PAUSED_NO_CONSENT:
                    return "PAUSED (explicit consent required)";
                case UNSUPPORTED_URL:
                    return "UNSUPPORTED (public HTTPS required)";
                case DISABLED:
                default:
                    return "DISABLED (job cancelled)";
            }
        }
    }

    public static final class EvaluatedCheck {
        public final CheckOutcome outcome;
        public final Watch updated;
        public final String detail;

        public EvaluatedCheck(CheckOutcome outcome, Watch updated, String detail) {
            this.outcome = outcome;
            this.updated = updated;
            this.detail = detail;
        }
    }

    // ---- Race-safe Coordinator (pure Java, JVM-testable) ----

    public interface BackingStore {
        List<Watch> load();
        void save(List<Watch> watches);
    }

    public interface PrivacyPolicy {
        boolean isBackgroundAllowed();
    }

    public interface SchedulerPort {
        ScheduleState schedule(Watch watch);
        void cancelSlot(int jobSlot);
    }

    /** Callback invoked strictly inside WatchCoordinator lock after save & validation pass. */
    public interface ResultPublisher {
        void publish(EvaluatedCheck evaluated);
    }

    public enum AbortReason {
        NONE,
        ZERO_HISTORY,
        DELETED,
        DISABLED,
        NO_CONSENT,
        UNSUPPORTED_URL,
        STALE_GENERATION,
        DAILY_LIMIT_REACHED
    }

    public static final class CheckSnapshot {
        public final Watch watch;
        public final long generation;
        public final AbortReason abortReason;

        CheckSnapshot(Watch watch, long generation, AbortReason abortReason) {
            this.watch = watch;
            this.generation = generation;
            this.abortReason = abortReason;
        }

        public boolean canProceed() {
            return abortReason == AbortReason.NONE && watch != null;
        }
    }

    public static final class CommitResult {
        public final boolean applied;
        public final AbortReason abortReason;
        public final EvaluatedCheck evaluated;

        CommitResult(boolean applied, AbortReason abortReason, EvaluatedCheck evaluated) {
            this.applied = applied;
            this.abortReason = abortReason;
            this.evaluated = evaluated;
        }
    }

    /**
     * Serializes all mutations and background check commits so deletes, disables, consent
     * revocations, privacy toggles, and concurrent checks can never lose updates or resurrect watches.
     */
    public static final class WatchCoordinator {
        private final Object lock = new Object();

        public Watch addWatch(BackingStore store, Watch draft, PrivacyPolicy policy, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = new ArrayList<>(store.load());
                int slot = allocateUniqueSlot(current);
                Watch slotted = draft.withSlotAndGeneration(slot, Math.max(1L, draft.configGeneration));
                ScheduleState state = policy.isBackgroundAllowed()
                    ? scheduler.schedule(slotted)
                    : ScheduleState.UNSCHEDULED_ZERO_HISTORY;
                Watch saved = slotted.withScheduleState(state);
                current.add(0, saved);
                current.sort(Comparator.comparingInt(w -> w.jobSlot));
                store.save(current);
                return saved;
            }
        }

        public Watch setWatchEnabled(BackingStore store, String watchId, boolean enabled,
                                     PrivacyPolicy policy, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = new ArrayList<>(store.load());
                int idx = findIndex(current, watchId);
                if (idx < 0) return null;
                Watch old = current.get(idx);
                Watch toggled = old.withEnabled(enabled, enabled ? old.scheduleState : ScheduleState.DISABLED);
                ScheduleState nextState;
                if (!enabled) {
                    scheduler.cancelSlot(old.jobSlot);
                    nextState = ScheduleState.DISABLED;
                } else if (!policy.isBackgroundAllowed()) {
                    scheduler.cancelSlot(old.jobSlot);
                    nextState = ScheduleState.UNSCHEDULED_ZERO_HISTORY;
                } else {
                    nextState = scheduler.schedule(toggled);
                }
                Watch updated = toggled.withScheduleState(nextState);
                current.set(idx, updated);
                store.save(current);
                return updated;
            }
        }

        public Watch setWatchConsent(BackingStore store, String watchId, boolean consentGranted,
                                     PrivacyPolicy policy, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = new ArrayList<>(store.load());
                int idx = findIndex(current, watchId);
                if (idx < 0) return null;
                Watch old = current.get(idx);
                Watch changed = old.withConsent(consentGranted, consentGranted ? old.scheduleState : ScheduleState.PAUSED_NO_CONSENT);
                ScheduleState nextState;
                if (!consentGranted) {
                    scheduler.cancelSlot(old.jobSlot);
                    nextState = ScheduleState.PAUSED_NO_CONSENT;
                } else if (!changed.enabled) {
                    scheduler.cancelSlot(old.jobSlot);
                    nextState = ScheduleState.DISABLED;
                } else if (!policy.isBackgroundAllowed()) {
                    scheduler.cancelSlot(old.jobSlot);
                    nextState = ScheduleState.UNSCHEDULED_ZERO_HISTORY;
                } else {
                    nextState = scheduler.schedule(changed);
                }
                Watch updated = changed.withScheduleState(nextState);
                current.set(idx, updated);
                store.save(current);
                return updated;
            }
        }

        public boolean removeWatch(BackingStore store, String watchId, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = new ArrayList<>(store.load());
                int idx = findIndex(current, watchId);
                if (idx < 0) return false;
                Watch removed = current.remove(idx);
                scheduler.cancelSlot(removed.jobSlot);
                store.save(current);
                return true;
            }
        }

        public void pauseAllForZeroHistory(BackingStore store, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = new ArrayList<>(store.load());
                boolean changed = false;
                for (int i = 0; i < current.size(); i++) {
                    Watch w = current.get(i);
                    scheduler.cancelSlot(w.jobSlot);
                    if (w.enabled && w.scheduleState != ScheduleState.UNSCHEDULED_ZERO_HISTORY) {
                        current.set(i, new Watch(w.id, w.jobSlot, w.label, w.url, w.intervalMinutes,
                            w.enabled, w.consentGranted, ScheduleState.UNSCHEDULED_ZERO_HISTORY,
                            w.lastTitle, w.lastCheckedMs, w.lastDayKey, w.checksToday, w.lastOutcome,
                            w.configGeneration + 1L));
                        changed = true;
                    }
                }
                if (changed) store.save(current);
            }
        }

        public void clearAll(BackingStore store, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = store.load();
                for (Watch w : current) {
                    scheduler.cancelSlot(w.jobSlot);
                }
                store.save(Collections.emptyList());
            }
        }

        public int restoreAll(BackingStore store, PrivacyPolicy policy, SchedulerPort scheduler) {
            synchronized (lock) {
                List<Watch> current = new ArrayList<>(store.load());
                if (!policy.isBackgroundAllowed()) {
                    for (Watch w : current) scheduler.cancelSlot(w.jobSlot);
                    pauseAllForZeroHistory(store, scheduler);
                    return 0;
                }
                int restored = 0;
                boolean changed = false;
                for (int i = 0; i < current.size(); i++) {
                    Watch w = current.get(i);
                    ScheduleState st = scheduler.schedule(w);
                    if (st == ScheduleState.ACTIVE) restored++;
                    if (st != w.scheduleState) {
                        current.set(i, w.withScheduleState(st));
                        changed = true;
                    }
                }
                if (changed) store.save(current);
                return restored;
            }
        }

        public CheckSnapshot beginCheck(BackingStore store, String watchId, String todayKey,
                                        PrivacyPolicy policy, SchedulerPort scheduler) {
            synchronized (lock) {
                if (!policy.isBackgroundAllowed()) {
                    return new CheckSnapshot(null, 0L, AbortReason.ZERO_HISTORY);
                }
                List<Watch> current = new ArrayList<>(store.load());
                int idx = findIndex(current, watchId);
                if (idx < 0) {
                    return new CheckSnapshot(null, 0L, AbortReason.DELETED);
                }
                Watch w = current.get(idx);
                if (!PrivacyEngine.isPublicHttpsUrl(w.url)) {
                    scheduler.cancelSlot(w.jobSlot);
                    current.set(idx, w.withScheduleState(ScheduleState.UNSUPPORTED_URL));
                    store.save(current);
                    return new CheckSnapshot(w, w.configGeneration, AbortReason.UNSUPPORTED_URL);
                }
                if (!w.consentGranted) {
                    scheduler.cancelSlot(w.jobSlot);
                    current.set(idx, w.withScheduleState(ScheduleState.PAUSED_NO_CONSENT));
                    store.save(current);
                    return new CheckSnapshot(w, w.configGeneration, AbortReason.NO_CONSENT);
                }
                if (!w.enabled) {
                    scheduler.cancelSlot(w.jobSlot);
                    current.set(idx, w.withScheduleState(ScheduleState.DISABLED));
                    store.save(current);
                    return new CheckSnapshot(w, w.configGeneration, AbortReason.DISABLED);
                }
                if (!w.canRunCheck(todayKey)) {
                    return new CheckSnapshot(w, w.configGeneration, AbortReason.DAILY_LIMIT_REACHED);
                }
                return new CheckSnapshot(w, w.configGeneration, AbortReason.NONE);
            }
        }

        /**
         * Re-reads the latest persisted list under lock and verifies privacy state, existence,
         * enabled/consent flags, config generation, and daily cap before persisting any outcome.
         */
        public CommitResult commitCheckResult(
                BackingStore store,
                CheckSnapshot snapshot,
                CheckOutcome rawStatus,
                String observedTitle,
                String detail,
                String todayKey,
                long nowMs,
                PrivacyPolicy policy
        ) {
            return commitAndPublish(store, snapshot, rawStatus, observedTitle, detail, todayKey, nowMs, policy, null);
        }

        /**
         * Atomically validates privacy state, watch existence, enabled/consent flags, generation,
         * and daily cap; persists the updated watch state; and invokes {@code publisher} (inbox +
         * notification) ALL inside the same coordinator lock so concurrent deletion, disable,
         * consent withdrawal, or Zero History activation cannot race between commit and delivery.
         */
        public CommitResult commitAndPublish(
                BackingStore store,
                CheckSnapshot snapshot,
                CheckOutcome rawStatus,
                String observedTitle,
                String detail,
                String todayKey,
                long nowMs,
                PrivacyPolicy policy,
                ResultPublisher publisher
        ) {
            synchronized (lock) {
                if (snapshot == null || snapshot.watch == null) {
                    return new CommitResult(false, AbortReason.DELETED, null);
                }
                if (!policy.isBackgroundAllowed()) {
                    return new CommitResult(false, AbortReason.ZERO_HISTORY, null);
                }
                List<Watch> current = new ArrayList<>(store.load());
                int idx = findIndex(current, snapshot.watch.id);
                if (idx < 0) {
                    return new CommitResult(false, AbortReason.DELETED, null);
                }
                Watch latest = current.get(idx);
                if (!latest.consentGranted) {
                    return new CommitResult(false, AbortReason.NO_CONSENT, null);
                }
                if (!latest.enabled) {
                    return new CommitResult(false, AbortReason.DISABLED, null);
                }
                if (!PrivacyEngine.isPublicHttpsUrl(latest.url)) {
                    return new CommitResult(false, AbortReason.UNSUPPORTED_URL, null);
                }
                if (latest.configGeneration != snapshot.generation || !latest.url.equals(snapshot.watch.url)) {
                    return new CommitResult(false, AbortReason.STALE_GENERATION, null);
                }
                if (!latest.canRunCheck(todayKey)) {
                    return new CommitResult(false, AbortReason.DAILY_LIMIT_REACHED, null);
                }
                EvaluatedCheck evaluated = evaluateCheck(latest, rawStatus, observedTitle, detail, todayKey, nowMs);
                current.set(idx, evaluated.updated);
                store.save(current);
                if (publisher != null) {
                    publisher.publish(evaluated);
                }
                return new CommitResult(true, AbortReason.NONE, evaluated);
            }
        }

        /** Runs a privacy-sensitive publish action strictly under coordinator lock if background is allowed. */
        public boolean runIfBackgroundAllowed(PrivacyPolicy policy, Runnable action) {
            synchronized (lock) {
                if (!policy.isBackgroundAllowed()) return false;
                if (action != null) action.run();
                return true;
            }
        }

        /** Publishes a watch notice only if background is allowed and the watch still exists with matching generation. */
        public boolean publishWatchNoticeIfCurrent(
                BackingStore store,
                String watchId,
                long expectedGeneration,
                PrivacyPolicy policy,
                Runnable action
        ) {
            synchronized (lock) {
                if (!policy.isBackgroundAllowed()) return false;
                List<Watch> current = store.load();
                int idx = findIndex(current, watchId);
                if (idx < 0) return false;
                Watch w = current.get(idx);
                if (!w.enabled || !w.consentGranted || w.configGeneration != expectedGeneration) return false;
                if (action != null) action.run();
                return true;
            }
        }

        /**
         * Runs {@code action} strictly under coordinator lock only when no persisted watch
         * occupies {@code jobSlot}, preventing a stale DELETED worker from cancelling a
         * newly added watch that reused the same slot.
         */
        public boolean runIfSlotUnoccupied(BackingStore store, int jobSlot, Runnable action) {
            synchronized (lock) {
                for (Watch w : store.load()) {
                    if (w.jobSlot == jobSlot) return false;
                }
                if (action != null) action.run();
                return true;
            }
        }

        /**
         * Coordinates a Zero History setting change with watch pausing under the same lock so no
         * in-flight worker can commit or publish across the toggle boundary.
         */
        public void applyPrivacyToggle(
                BackingStore store,
                SchedulerPort scheduler,
                Runnable persistSettingSync,
                boolean zeroHistoryEnabled
        ) {
            synchronized (lock) {
                if (persistSettingSync != null) {
                    persistSettingSync.run();
                }
                if (zeroHistoryEnabled) {
                    pauseAllForZeroHistory(store, scheduler);
                }
            }
        }

        private static int findIndex(List<Watch> list, String id) {
            if (id == null) return -1;
            for (int i = 0; i < list.size(); i++) {
                if (id.equals(list.get(i).id)) return i;
            }
            return -1;
        }
    }

    private PageWatchStore() {}

    public static int clampInterval(int requestedMinutes) {
        return Math.max(MIN_INTERVAL_MINUTES, Math.min(requestedMinutes, 10_080));
    }

    public static int allocateUniqueSlot(Collection<Watch> existing) {
        Set<Integer> used = new HashSet<>();
        if (existing != null) for (Watch w : existing) used.add(w.jobSlot);
        for (int slot = 1; slot <= 16_000; slot++) {
            if (!used.contains(slot)) return slot;
        }
        return (int) (System.currentTimeMillis() & 0x3FFF) + 1;
    }

    public static String todayUtcKey(long nowMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(nowMs));
    }

    public static String validateNewWatch(String url, boolean consentGranted) {
        if (!PrivacyEngine.isPublicHttpsUrl(url)) {
            return "Only public HTTPS URLs can be watched.";
        }
        if (!consentGranted) {
            return "Please confirm consent before scheduling background checks.";
        }
        return null;
    }

    /** Evaluates a completed fetch against persisted prior observation and enforces daily check caps. */
    public static EvaluatedCheck evaluateCheck(
            Watch watch,
            CheckOutcome rawStatus,
            String observedTitle,
            String detail,
            String todayKey,
            long nowMs
    ) {
        int nextCount = todayKey.equals(watch.lastDayKey) ? watch.checksToday + 1 : 1;
        String cleanTitle = observedTitle == null ? "" : observedTitle.trim();
        if (rawStatus == CheckOutcome.DAILY_LIMIT_REACHED) {
            return new EvaluatedCheck(CheckOutcome.DAILY_LIMIT_REACHED, watch,
                "Daily limit reached (" + watch.checksToday + "/" + watch.maxChecksPerDay() + ").");
        }
        if (rawStatus == CheckOutcome.BLOCKED || rawStatus == CheckOutcome.FAILED || rawStatus == CheckOutcome.UNSUPPORTED) {
            Watch next = new Watch(watch.id, watch.jobSlot, watch.label, watch.url, watch.intervalMinutes,
                watch.enabled, watch.consentGranted, watch.scheduleState, watch.lastTitle, nowMs, todayKey,
                nextCount, rawStatus.name(), watch.configGeneration);
            return new EvaluatedCheck(rawStatus, next, detail);
        }
        if (cleanTitle.isEmpty()) {
            Watch next = new Watch(watch.id, watch.jobSlot, watch.label, watch.url, watch.intervalMinutes,
                watch.enabled, watch.consentGranted, watch.scheduleState, watch.lastTitle, nowMs, todayKey,
                nextCount, CheckOutcome.UNSUPPORTED.name(), watch.configGeneration);
            return new EvaluatedCheck(CheckOutcome.UNSUPPORTED, next,
                "Reachable, but page exposes no HTML <title> to compare.");
        }
        if (watch.lastTitle.isEmpty()) {
            Watch next = new Watch(watch.id, watch.jobSlot, watch.label, watch.url, watch.intervalMinutes,
                watch.enabled, watch.consentGranted, watch.scheduleState, cleanTitle, nowMs, todayKey,
                nextCount, CheckOutcome.INITIAL_BASELINE.name(), watch.configGeneration);
            return new EvaluatedCheck(CheckOutcome.INITIAL_BASELINE, next,
                "Initial baseline saved: \"" + cleanTitle + "\". Future checks will compare against it.");
        }
        if (watch.lastTitle.equals(cleanTitle)) {
            Watch next = new Watch(watch.id, watch.jobSlot, watch.label, watch.url, watch.intervalMinutes,
                watch.enabled, watch.consentGranted, watch.scheduleState, cleanTitle, nowMs, todayKey,
                nextCount, CheckOutcome.UNCHANGED.name(), watch.configGeneration);
            return new EvaluatedCheck(CheckOutcome.UNCHANGED, next,
                "Unchanged (\"" + cleanTitle + "\").");
        }
        Watch next = new Watch(watch.id, watch.jobSlot, watch.label, watch.url, watch.intervalMinutes,
            watch.enabled, watch.consentGranted, watch.scheduleState, cleanTitle, nowMs, todayKey,
            nextCount, CheckOutcome.CHANGED.name(), watch.configGeneration);
        return new EvaluatedCheck(CheckOutcome.CHANGED, next,
            "Title changed: \"" + watch.lastTitle + "\" → \"" + cleanTitle + "\".");
    }

    public static String serialize(Watch w) {
        return esc(w.id) + "\t" + w.jobSlot + "\t" + esc(w.label) + "\t" + esc(w.url) + "\t"
            + w.intervalMinutes + "\t" + (w.enabled ? "1" : "0") + "\t"
            + (w.consentGranted ? "1" : "0") + "\t" + w.scheduleState.name() + "\t"
            + esc(w.lastTitle) + "\t" + w.lastCheckedMs + "\t"
            + esc(w.lastDayKey) + "\t" + w.checksToday + "\t" + esc(w.lastOutcome) + "\t"
            + w.configGeneration;
    }

    public static Watch deserialize(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] p = raw.split("\t", -1);
        if (p.length < 13) return null;
        try {
            ScheduleState st;
            try { st = ScheduleState.valueOf(p[7]); } catch (Exception e) { st = ScheduleState.DISABLED; }
            long gen = p.length >= 14 ? Long.parseLong(p[13]) : 1L;
            return new Watch(unesc(p[0]), Integer.parseInt(p[1]), unesc(p[2]), unesc(p[3]),
                Integer.parseInt(p[4]), "1".equals(p[5]), "1".equals(p[6]), st,
                unesc(p[8]), Long.parseLong(p[9]), unesc(p[10]), Integer.parseInt(p[11]), unesc(p[12]), gen);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean detectTitleChange(String previousTitle, String newTitle) {
        String prev = previousTitle == null ? "" : previousTitle.trim();
        String next = newTitle == null ? "" : newTitle.trim();
        return !prev.isEmpty() && !next.isEmpty() && !prev.equals(next);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    private static String unesc(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                if (n == 't') out.append('\t');
                else if (n == 'n') out.append('\n');
                else out.append(n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
