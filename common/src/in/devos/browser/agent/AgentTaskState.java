package in.devos.browser.agent;

import java.util.Locale;

/**
 * Explicit lifecycle states for an autonomous agent task.
 * Only COMPLETED means the planner finished the goal; limits and errors use distinct terminal states.
 */
public enum AgentTaskState {
    QUEUED(false),
    RUNNING(false),
    PAUSED(false),
    AWAITING_APPROVAL(false),
    COMPLETED(true),
    FAILED(true),
    CANCELLED(true),
    TIMED_OUT(true),
    STEP_LIMIT_REACHED(true),
    OUTCOME_UNKNOWN(true);

    private final boolean terminal;

    AgentTaskState(boolean terminal) {
        this.terminal = terminal;
    }

    public boolean isTerminal() {
        return terminal;
    }

    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String displayLabel() {
        return name().replace('_', ' ');
    }
}
