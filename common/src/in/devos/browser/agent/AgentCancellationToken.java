package in.devos.browser.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * Cooperative cancellation and pause/resume token for autonomous agent tasks.
 * Supports immediate cancel listeners so blocking model calls, browser waits,
 * and approval latches unwind promptly instead of hanging until timeout.
 */
public final class AgentCancellationToken {
    private volatile boolean cancelled;
    private volatile boolean paused;
    private final List<Runnable> cancelListeners = new ArrayList<>();

    public void cancel() {
        List<Runnable> toRun;
        synchronized (this) {
            if (cancelled) return;
            cancelled = true;
            paused = false;
            toRun = new ArrayList<>(cancelListeners);
            cancelListeners.clear();
            notifyAll();
        }
        for (Runnable r : toRun) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    public void onCancel(Runnable listener) {
        if (listener == null) return;
        boolean runNow = false;
        synchronized (this) {
            if (cancelled) {
                runNow = true;
            } else {
                cancelListeners.add(listener);
            }
        }
        if (runNow) {
            try {
                listener.run();
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized void removeCancelListener(Runnable listener) {
        cancelListeners.remove(listener);
    }

    public synchronized void setPaused(boolean value) {
        if (cancelled) return;
        paused = value;
        if (!paused) notifyAll();
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public boolean isPaused() {
        return paused;
    }

    public synchronized void awaitIfPaused() throws InterruptedException {
        while (paused && !cancelled) {
            wait(250);
        }
    }

    public synchronized void sleepCancellable(long millis) throws InterruptedException {
        if (millis <= 0L || cancelled) return;
        long deadline = System.currentTimeMillis() + millis;
        while (!cancelled) {
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0L) return;
            wait(Math.min(remain, 100L));
        }
    }
}
