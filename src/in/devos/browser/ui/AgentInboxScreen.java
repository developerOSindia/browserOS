package in.devos.browser.ui;

import in.devos.browser.agent.AgentInbox;

/**
 * Shared in-memory Agent Inbox instance used by CronBotScheduler, WorkflowStudio, and AgentInboxScreenKt.
 */
public final class AgentInboxScreen {
    private static final AgentInbox SHARED_INBOX = new AgentInbox();

    public static AgentInbox shared() {
        return SHARED_INBOX;
    }

    private AgentInboxScreen() {}
}
