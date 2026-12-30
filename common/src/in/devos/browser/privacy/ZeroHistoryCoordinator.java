package in.devos.browser.privacy;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Pure-Java process-wide privacy boundary lock coordinating Zero History checks, writes,
 * toggles, and wipes with strict lock ordering:
 *
 * <ol>
 *   <li>{@link #SHARED} (outermost privacy boundary lock)</li>
 *   <li>Component locks ({@code DevOsDb} monitor, {@code PageWatchStore.WatchCoordinator},
 *       {@code BotMemoryStore.MemoryCoordinator}, {@code AgentInbox} monitor)</li>
 * </ol>
 *
 * <p>Never acquire {@link #SHARED} while already holding a component lock.
 * Keeping this class free of Android imports allows deterministic JVM concurrency tests.
 */
public final class ZeroHistoryCoordinator {
    /** Process-wide privacy boundary coordinator shared by all storage and background writers. */
    public static final ZeroHistoryCoordinator SHARED = new ZeroHistoryCoordinator();

    /** Optional hook for deterministic concurrency tests (unused / null in production). */
    public interface BoundaryListener {
        /** Called right after entering a guarded write/call and before acquiring the boundary lock. */
        default void onBeforeAcquire() {}

        /** Called inside the boundary lock right before evaluating {@code isHistoryAllowed}. */
        default void onBeforeCheck() {}
    }

    private final Object lock = new Object();
    private volatile BoundaryListener boundaryListener;

    public ZeroHistoryCoordinator() {}

    /** Installs or clears a test hook for pausing/observing lock transitions. */
    public void setBoundaryListener(BoundaryListener listener) {
        this.boundaryListener = listener;
    }

    /**
     * Re-checks {@code isHistoryAllowed} inside the privacy boundary lock and executes
     * {@code write} only if history tracking is permitted.
     *
     * @return {@code true} if {@code write} ran; {@code false} if blocked by Zero History.
     */
    public boolean runIfHistoryAllowed(BooleanSupplier isHistoryAllowed, Runnable write) {
        final BoundaryListener listener = boundaryListener;
        if (listener != null) {
            listener.onBeforeAcquire();
        }
        synchronized (lock) {
            if (listener != null) {
                listener.onBeforeCheck();
            }
            if (isHistoryAllowed == null || !isHistoryAllowed.getAsBoolean()) {
                return false;
            }
            if (write != null) {
                write.run();
            }
            return true;
        }
    }

    /**
     * Re-checks {@code isHistoryAllowed} inside the privacy boundary lock and returns
     * {@code write.get()} if permitted, or {@code fallback} if blocked by Zero History.
     */
    public <T> T callIfHistoryAllowed(BooleanSupplier isHistoryAllowed, T fallback, Supplier<T> write) {
        final BoundaryListener listener = boundaryListener;
        if (listener != null) {
            listener.onBeforeAcquire();
        }
        synchronized (lock) {
            if (listener != null) {
                listener.onBeforeCheck();
            }
            if (isHistoryAllowed == null || !isHistoryAllowed.getAsBoolean()) {
                return fallback;
            }
            return write == null ? fallback : write.get();
        }
    }

    /**
     * Atomically persists the Zero History setting and, when enabling Zero History,
     * executes {@code wipeAction} under the same boundary lock so no concurrent writer
     * can persist data between the preference change and the wipe.
     */
    public void applyToggle(Consumer<Boolean> persistSettingSync, boolean zeroHistoryEnabled, Runnable wipeAction) {
        synchronized (lock) {
            if (persistSettingSync != null) {
                persistSettingSync.accept(zeroHistoryEnabled);
            }
            if (zeroHistoryEnabled && wipeAction != null) {
                wipeAction.run();
            }
        }
    }

    /** Executes {@code action} exclusively under the outermost privacy boundary lock. */
    public void runExclusive(Runnable action) {
        synchronized (lock) {
            if (action != null) {
                action.run();
            }
        }
    }
}
