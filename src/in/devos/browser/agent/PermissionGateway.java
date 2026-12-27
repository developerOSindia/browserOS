package in.devos.browser.agent;

import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

/**
 * Deterministic security gateway enforced OUTSIDE the AI model.
 * Prevents unauthorized side effects, SSRF, infinite loops, and excessive step budgets.
 */
public final class PermissionGateway {
    public enum Verdict {
        ALLOW,
        REQUIRE_APPROVAL,
        DENY
    }

    public static final class Decision {
        public final Verdict verdict;
        public final String reason;

        public Decision(Verdict verdict, String reason) {
            this.verdict = verdict;
            this.reason = reason;
        }
    }

    public final int maxSteps;
    public final long maxDurationMs;
    public final int maxRepeatPerAction;
    private final Set<String> allowedDomains;

    public PermissionGateway(int maxSteps, long maxDurationMs, int maxRepeatPerAction, Set<String> allowedDomains) {
        this.maxSteps = Math.max(1, maxSteps);
        this.maxDurationMs = Math.max(5_000L, maxDurationMs);
        this.maxRepeatPerAction = Math.max(1, maxRepeatPerAction);
        this.allowedDomains = allowedDomains == null ? Collections.emptySet() : new HashSet<>(allowedDomains);
    }

    public static PermissionGateway defaultFor(AgentMode mode) {
        if (mode == AgentMode.RESEARCH) {
            return new PermissionGateway(12, 180_000L, 2, null);
        }
        if (mode == AgentMode.COPILOT) {
            return new PermissionGateway(8, 120_000L, 2, null);
        }
        if (mode == AgentMode.SCHEDULED) {
            return new PermissionGateway(6, 90_000L, 1, null);
        }
        return new PermissionGateway(1, 30_000L, 1, null);
    }

    public Decision evaluate(AgentMode mode, AgentTool tool, AgentAction action,
                             int stepIndex, long elapsedMs, int repeatCount) {
        if (tool == null) {
            return new Decision(Verdict.DENY, "Unknown or disallowed tool: " + action.tool);
        }
        if (stepIndex >= maxSteps) {
            return new Decision(Verdict.DENY, "Step budget reached (" + maxSteps + ")");
        }
        if (elapsedMs > maxDurationMs) {
            return new Decision(Verdict.DENY, "Time budget exceeded");
        }
        if (repeatCount >= maxRepeatPerAction) {
            return new Decision(Verdict.DENY, "Repeated action blocked to prevent loop: " + tool.name);
        }
        if (!tool.hasRequiredParams(action.args)) {
            return new Decision(Verdict.DENY, "Missing required parameters for " + tool.name);
        }
        // Validate any URL argument against SSRF and optional domain allowlist
        String urlArg = action.args.get("url");
        if (urlArg != null && !urlArg.isEmpty()) {
            if (!PrivacyEngine.isPublicHttpsUrl(urlArg)) {
                return new Decision(Verdict.DENY, "Blocked non-public or insecure URL: " + urlArg);
            }
            if (!allowedDomains.isEmpty()) {
                String host = PrivacyEngine.hostOf(urlArg);
                boolean matched = false;
                for (String allowed : allowedDomains) {
                    String a = allowed.toLowerCase(Locale.ROOT);
                    if (host.equals(a) || host.endsWith("." + a)) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return new Decision(Verdict.REQUIRE_APPROVAL, "Domain outside approved scope: " + host);
                }
            }
        }
        // Assistant mode never executes browser actions
        if (mode == AgentMode.ASSISTANT) {
            return new Decision(Verdict.DENY, "Assistant mode cannot execute browser tools");
        }
        // High-risk actions ALWAYS require explicit user approval
        if (tool.riskLevel == RiskLevel.HIGH) {
            return new Decision(Verdict.REQUIRE_APPROVAL, "High-risk action requires explicit user approval");
        }
        // Copilot mode asks approval for every tool call
        if (mode == AgentMode.COPILOT) {
            return new Decision(Verdict.REQUIRE_APPROVAL, "Copilot mode requests approval before executing " + tool.name);
        }
        // Research & Scheduled auto-allow LOW risk; MEDIUM requires approval except safe report/note creation in RESEARCH
        if (tool.riskLevel == RiskLevel.LOW) {
            return new Decision(Verdict.ALLOW, "Low-risk read-only tool");
        }
        if (mode == AgentMode.RESEARCH && ("create_note".equals(tool.name) || "export_report".equals(tool.name) || "save_article".equals(tool.name))) {
            return new Decision(Verdict.ALLOW, "Allowed local workspace save within approved research task");
        }
        return new Decision(Verdict.REQUIRE_APPROVAL, "Medium-risk action requires user approval");
    }
}
