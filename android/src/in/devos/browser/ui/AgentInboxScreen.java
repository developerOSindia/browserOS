package in.devos.browser.ui;

import android.content.Context;
import in.devos.browser.agent.AgentInbox;
import in.devos.browser.privacy.ZeroHistoryCoordinator;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.storage.ZeroHistoryPolicy;

/**
 * Shared Agent Inbox instance backed by SQLite when Zero History is disabled.
 * Never persists private-mode or zero-history items.
 *
 * Lock order: ZeroHistoryCoordinator.SHARED -> AgentInboxScreen.class -> AgentInbox/DevOsDb.
 */
public final class AgentInboxScreen {
    private static final AgentInbox SHARED_INBOX = new AgentInbox();
    private static volatile boolean initialized;

    public static AgentInbox shared() {
        return SHARED_INBOX;
    }

    public static AgentInbox shared(Context context) {
        if (context != null) {
            final Context appCtx = context.getApplicationContext();
            ZeroHistoryCoordinator.SHARED.runExclusive(() -> {
                synchronized (AgentInboxScreen.class) {
                    boolean zeroHistory = appCtx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
                        .getBoolean("no_history_tracking", true);
                    if (zeroHistory) {
                        SHARED_INBOX.setPersistence(null);
                        initialized = false;
                    } else if (!initialized) {
                        SHARED_INBOX.loadExisting(DevOsDb.get(appCtx).loadInboxItems(200));
                        SHARED_INBOX.setPersistence(new AgentInbox.Persistence() {
                            @Override public void onUpsert(AgentInbox.Item item) {
                                DevOsDb.get(appCtx).upsertInboxItemIfAllowed(item);
                            }

                            @Override public void onUpsert(AgentInbox.Item item, long expectedEpoch) {
                                ZeroHistoryCoordinator.SHARED.runExclusive(() -> {
                                    if (!ZeroHistoryPolicy.isHistoryAllowed(appCtx)
                                            || !SHARED_INBOX.isClearEpochCurrent(expectedEpoch)) {
                                        return;
                                    }
                                    DevOsDb.get(appCtx).upsertInboxItem(item);
                                });
                            }

                            @Override public void onClear() {
                                ZeroHistoryCoordinator.SHARED.runExclusive(() ->
                                    DevOsDb.get(appCtx).clearInboxItems());
                            }

                            @Override public void onClear(long expectedEpoch) {
                                ZeroHistoryCoordinator.SHARED.runExclusive(() -> {
                                    if (SHARED_INBOX.isClearEpochCurrent(expectedEpoch)) {
                                        DevOsDb.get(appCtx).clearInboxItems();
                                    }
                                });
                            }
                        });
                        initialized = true;
                    }
                }
            });
        }
        return SHARED_INBOX;
    }

    /**
     * Detaches persistence, marks uninitialized, and clears in-memory inbox items.
     * Safe to invoke while holding {@link ZeroHistoryCoordinator#SHARED} without acquiring
     * {@code AgentInboxScreen.class} (no lock inversion with {@link #shared(Context)}).
     */
    public static void clearLocked() {
        clearLocked(true);
    }

    /**
     * Clears in-memory inbox items and bumps the clear epoch while holding
     * {@link ZeroHistoryCoordinator#SHARED} (without acquiring {@code AgentInboxScreen.class}).
     * When {@code detachPersistence} is {@code true} (Zero History enabled), also detaches
     * SQLite persistence and resets {@code initialized}. When {@code false} (manual wipe while
     * Zero History remains OFF), keeps persistence attached so post-wipe items written via an
     * already-held {@link AgentInbox} reference persist cleanly at the new epoch.
     */
    public static void clearLocked(boolean detachPersistence) {
        if (detachPersistence) {
            SHARED_INBOX.setPersistence(null);
            initialized = false;
        }
        SHARED_INBOX.clearMemoryOnly();
    }

    private AgentInboxScreen() {}
}
