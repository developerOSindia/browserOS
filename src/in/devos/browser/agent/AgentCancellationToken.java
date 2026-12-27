package in.devos.browser.agent;

/**
 * Cooperative cancellation and pause/resume token for autonomous agent tasks.
 */
public final class AgentCancellationToken {
    private volatile boolean cancelled;
    private volatile boolean paused;

    public synchronized void cancel() {
        cancelled = true;
        paused = false;
        notifyAll();
    }

    public synchronized void setPaused(boolean value) {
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
}
