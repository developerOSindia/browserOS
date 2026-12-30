package in.devos.browser.agent;

import java.util.*;

/**
 * Pure-Java structured bot-to-bot handoff work packet (inspired by kwant/gawkbot/suparagent).
 *
 * Security invariants:
 * - Bounded hop depth (MAX_HANDOFF_DEPTH = 2) prevents infinite handoff loops.
 * - Rejects self-handoffs.
 * - Narrow-only permissions: carried allowedTools is strictly the intersection of sender,
 *   receiver, and parent packet scopes; carried allowedDomains only gets stricter.
 * - All handed-off context is sanitized and marked untrusted before reaching the next bot.
 */
public final class AgentHandoff {
    public static final int MAX_HANDOFF_DEPTH = 2;
    public static final int MAX_CONTEXT_CHARS = 2400;

    public static final class WorkPacket {
        public final String id;
        public final String fromBotId;
        public final String fromBotName;
        public final String toBotId;
        public final String toBotName;
        public final String goal;
        public final String untrustedContext;
        public final List<AgentMemory.Citation> citations;
        public final int hopDepth;
        public final Set<String> allowedDomains;
        public final boolean restrictDomains;
        public final boolean hardRestrictDomains;
        public final Set<String> hardAllowedDomains;
        public final Set<String> allowedTools;

        WorkPacket(String id, String fromBotId, String fromBotName, String toBotId, String toBotName,
                   String goal, String untrustedContext, List<AgentMemory.Citation> citations,
                   int hopDepth, Set<String> allowedDomains, Set<String> allowedTools) {
            this(id, fromBotId, fromBotName, toBotId, toBotName, goal, untrustedContext,
                citations, hopDepth, allowedDomains != null, allowedDomains,
                allowedDomains != null, allowedDomains, allowedTools);
        }

        WorkPacket(String id, String fromBotId, String fromBotName, String toBotId, String toBotName,
                   String goal, String untrustedContext, List<AgentMemory.Citation> citations,
                   int hopDepth, boolean restrictDomains, Set<String> allowedDomains, Set<String> allowedTools) {
            this(id, fromBotId, fromBotName, toBotId, toBotName, goal, untrustedContext,
                citations, hopDepth, restrictDomains, allowedDomains,
                restrictDomains, allowedDomains, allowedTools);
        }

        WorkPacket(String id, String fromBotId, String fromBotName, String toBotId, String toBotName,
                   String goal, String untrustedContext, List<AgentMemory.Citation> citations,
                   int hopDepth, boolean restrictDomains, Set<String> allowedDomains,
                   boolean hardRestrictDomains, Set<String> hardAllowedDomains, Set<String> allowedTools) {
            this.id = id;
            this.fromBotId = fromBotId;
            this.fromBotName = fromBotName;
            this.toBotId = toBotId;
            this.toBotName = toBotName;
            this.goal = goal == null ? "" : goal.trim();
            this.untrustedContext = untrustedContext == null ? "" : untrustedContext;
            this.citations = Collections.unmodifiableList(new ArrayList<>(citations == null ? Collections.emptyList() : citations));
            this.hopDepth = hopDepth;
            this.restrictDomains = restrictDomains;
            this.allowedDomains = Collections.unmodifiableSet(new LinkedHashSet<>(allowedDomains == null ? Collections.emptySet() : allowedDomains));
            this.hardRestrictDomains = hardRestrictDomains;
            this.hardAllowedDomains = Collections.unmodifiableSet(new LinkedHashSet<>(hardAllowedDomains == null ? Collections.emptySet() : hardAllowedDomains));
            this.allowedTools = Collections.unmodifiableSet(new LinkedHashSet<>(allowedTools == null ? Collections.emptySet() : allowedTools));
        }

        /** Returns null if unrestricted, or an immutable domain set (possibly empty/disjoint = fail closed). */
        public Set<String> allowedDomainsOrNull() {
            return restrictDomains ? allowedDomains : null;
        }

        /** Returns null if no non-overridable domain restriction, or an immutable domain set. */
        public Set<String> hardAllowedDomainsOrNull() {
            return hardRestrictDomains ? hardAllowedDomains : null;
        }

        public String formatUntrustedPromptBlock() {
            StringBuilder sb = new StringBuilder();
            sb.append("Handoff from @").append(fromBotId).append(" (hop ").append(hopDepth)
                .append("/").append(MAX_HANDOFF_DEPTH).append(").\n");
            sb.append("<<<UNTRUSTED_WEBPAGE_DATA source=\"handoff:@").append(fromBotId).append("\">>>\n");
            sb.append(untrustedContext).append("\n");
            if (!citations.isEmpty()) {
                sb.append("Sources:\n");
                for (int i = 0; i < Math.min(citations.size(), 8); i++) {
                    AgentMemory.Citation c = citations.get(i);
                    sb.append("- ").append(c.title).append(" (").append(c.url).append(")\n");
                }
            }
            sb.append("<<<END_UNTRUSTED_WEBPAGE_DATA>>>");
            return sb.toString();
        }
    }

    public static final class CreationResult {
        public final WorkPacket packet;
        public final String error;

        private CreationResult(WorkPacket packet, String error) {
            this.packet = packet;
            this.error = error;
        }

        public boolean isOk() { return packet != null; }
    }

    private AgentHandoff() {}

    public static CreationResult createPacket(
            AgentStudio.Profile fromBot,
            AgentStudio.Profile toBot,
            String goal,
            String rawContext,
            List<AgentMemory.Citation> citations,
            int currentHopDepth,
            Set<String> parentAllowedDomains,
            Set<String> parentAllowedTools
    ) {
        return createPacket(fromBot, toBot, goal, rawContext, citations, currentHopDepth,
            parentAllowedDomains, null, parentAllowedTools);
    }

    /**
     * Creates a narrow-only handoff work packet preserving both overridable task domains and
     * non-overridable bot/handoff {@code parentHardDomains}. Any {@code null} domain set means
     * unrestricted; any non-null empty set fails closed.
     */
    public static CreationResult createPacket(
            AgentStudio.Profile fromBot,
            AgentStudio.Profile toBot,
            String goal,
            String rawContext,
            List<AgentMemory.Citation> citations,
            int currentHopDepth,
            Set<String> parentAllowedDomains,
            Set<String> parentHardDomains,
            Set<String> parentAllowedTools
    ) {
        if (fromBot == null || toBot == null) {
            return new CreationResult(null, "Both source and destination bots are required.");
        }
        if (fromBot.id.equals(toBot.id)) {
            return new CreationResult(null, "Cannot hand off a task from @" + fromBot.id + " to itself.");
        }
        if (currentHopDepth >= MAX_HANDOFF_DEPTH) {
            return new CreationResult(null, "Handoff limit reached (" + MAX_HANDOFF_DEPTH + " hops). Run a fresh task to continue.");
        }
        String cleanGoal = goal == null ? "" : goal.trim();
        if (cleanGoal.isEmpty()) {
            cleanGoal = "Review the handed-off context from @" + fromBot.id + " and complete your role: " + toBot.role;
        }
        // Narrow-only permissions: intersect sender, receiver, and parent task tools!
        Set<String> fromAndParent = AgentStudio.effectiveAllowedTools(fromBot, parentAllowedTools);
        Set<String> narrowedTools = AgentStudio.effectiveAllowedTools(toBot, fromAndParent);

        // Domain scope only narrows across hops! null = unrestricted, non-null empty = fail-closed.
        Set<String> fromDom = AgentStudio.effectiveAllowedDomains(fromBot, parentAllowedDomains);
        Set<String> narrowedDom = AgentStudio.effectiveAllowedDomains(toBot, fromDom);
        boolean restrictDom = narrowedDom != null;

        // Non-overridable bot/handoff domain restrictions accumulate strictly across every hop.
        Set<String> fromHard = AgentStudio.effectiveAllowedDomains(fromBot, parentHardDomains);
        Set<String> narrowedHard = AgentStudio.effectiveAllowedDomains(toBot, fromHard);
        boolean hardRestrictDom = narrowedHard != null;

        String sanitized = AgentMemory.sanitizeUntrustedText(rawContext == null ? "" : rawContext, MAX_CONTEXT_CHARS);
        String id = "ho-" + System.currentTimeMillis() + "-" + fromBot.id + "-" + toBot.id;
        WorkPacket packet = new WorkPacket(
            id, fromBot.id, fromBot.name, toBot.id, toBot.name,
            cleanGoal, sanitized, citations, currentHopDepth + 1,
            restrictDom, narrowedDom, hardRestrictDom, narrowedHard, narrowedTools
        );
        return new CreationResult(packet, null);
    }
}
