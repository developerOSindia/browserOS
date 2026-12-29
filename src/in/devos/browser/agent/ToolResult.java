package in.devos.browser.agent;

/**
 * Structured outcome returned by tool execution so the runtime never infers success from free-form text.
 */
public final class ToolResult {
    public enum Status {
        OK,
        ERROR,
        DENIED,
        REJECTED,
        PAUSED_FOR_USER,
        UNSUPPORTED,
        OUTCOME_UNKNOWN
    }

    public final Status status;
    public final String message;
    public final String url;
    public final String title;
    public final String observationId;
    public final boolean retryable;
    public final boolean untrusted;
    public final boolean evidence;
    public final String pauseReason;

    public ToolResult(
            Status status,
            String message,
            String url,
            String title,
            String observationId,
            boolean retryable,
            boolean untrusted,
            boolean evidence,
            String pauseReason
    ) {
        this.status = status == null ? Status.ERROR : status;
        this.message = message == null ? "" : message;
        this.url = url == null ? "" : url;
        this.title = title == null ? "" : title;
        this.observationId = observationId == null ? "" : observationId;
        this.retryable = retryable;
        this.untrusted = untrusted;
        this.evidence = evidence;
        this.pauseReason = pauseReason == null ? "" : pauseReason;
    }

    public static ToolResult ok(String message) {
        return new ToolResult(Status.OK, message, "", "", "", false, false, false, "");
    }

    public static ToolResult okUntrusted(String message, String url, String title, String observationId, boolean evidence) {
        return new ToolResult(Status.OK, message, url, title, observationId, false, true, evidence, "");
    }

    public static ToolResult error(String message, boolean retryable) {
        return new ToolResult(Status.ERROR, message, "", "", "", retryable, false, false, "");
    }

    public static ToolResult denied(String message) {
        return new ToolResult(Status.DENIED, message, "", "", "", false, false, false, "");
    }

    public static ToolResult rejected(String message) {
        return new ToolResult(Status.REJECTED, message, "", "", "", false, false, false, "");
    }

    public static ToolResult pausedForUser(String pauseReason, String message, String url, String title) {
        return new ToolResult(Status.PAUSED_FOR_USER, message, url, title, "", false, true, false, pauseReason);
    }

    public static ToolResult unsupported(String message) {
        return new ToolResult(Status.UNSUPPORTED, message, "", "", "", false, false, false, "");
    }

    public static ToolResult outcomeUnknown(String message, String url, String title) {
        return new ToolResult(Status.OUTCOME_UNKNOWN, message, url, title, "", false, true, false, "");
    }

    public boolean isOk() {
        return status == Status.OK;
    }

    public ToolResult withMessage(String newMessage) {
        return new ToolResult(status, newMessage, url, title, observationId, retryable, untrusted, evidence, pauseReason);
    }

    public String summaryForHistory() {
        if (status == Status.OK) return message;
        return status.name() + ": " + message;
    }
}
