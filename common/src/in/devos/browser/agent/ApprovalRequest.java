package in.devos.browser.agent;

import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

/**
 * Immutable approval request bound to the exact tool, arguments, destination host,
 * exact destination URL (for one-time out-of-scope approval), active page URL, and
 * DOM observation ID. Revalidated immediately prior to execution.
 */
public final class ApprovalRequest {
    public static final long DEFAULT_TTL_MS = 5L * 60L * 1000L;

    public final String toolName;
    public final RiskLevel riskLevel;
    public final Map<String, String> normalizedArgs;
    public final String destinationHost;
    public final String destinationUrl;
    public final String pageUrl;
    public final String observationId;
    public final String reason;
    public final long createdAtMs;
    public final long expiresAtMs;
    public final boolean requiresObservationBinding;
    public final boolean outOfScopeApproval;

    public ApprovalRequest(
            String toolName,
            RiskLevel riskLevel,
            Map<String, String> args,
            String pageUrl,
            String observationId,
            String reason
    ) {
        this(toolName, riskLevel, args, pageUrl, observationId, reason, false, "", System.currentTimeMillis(), DEFAULT_TTL_MS);
    }

    public ApprovalRequest(
            String toolName,
            RiskLevel riskLevel,
            Map<String, String> args,
            String pageUrl,
            String observationId,
            String reason,
            boolean outOfScopeApproval,
            String destinationUrl,
            long createdAtMs,
            long ttlMs
    ) {
        this.toolName = toolName == null ? "" : toolName.trim();
        this.riskLevel = riskLevel == null ? RiskLevel.HIGH : riskLevel;
        TreeMap<String, String> sorted = new TreeMap<>();
        if (args != null) {
            for (Map.Entry<String, String> e : args.entrySet()) {
                if (e.getKey() != null) {
                    sorted.put(e.getKey().trim(), e.getValue() == null ? "" : e.getValue());
                }
            }
        }
        this.normalizedArgs = Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
        this.pageUrl = pageUrl == null ? "" : pageUrl.trim();
        String urlArg = this.normalizedArgs.get("url");
        String resolvedDest = (destinationUrl != null && !destinationUrl.trim().isEmpty())
            ? destinationUrl.trim()
            : ((urlArg != null && !urlArg.trim().isEmpty()) ? urlArg.trim() : this.pageUrl);
        this.destinationUrl = resolvedDest;
        this.destinationHost = PrivacyEngine.hostOf(resolvedDest);
        this.observationId = observationId == null ? "" : observationId.trim();
        this.reason = reason == null ? "" : reason.trim();
        this.createdAtMs = createdAtMs;
        this.expiresAtMs = createdAtMs + Math.max(1_000L, ttlMs);
        this.requiresObservationBinding = "click_element".equals(this.toolName)
                || "fill_form_field".equals(this.toolName)
                || "submit_form".equals(this.toolName);
        this.outOfScopeApproval = outOfScopeApproval;
    }

    public static ApprovalRequest forAction(AgentTool tool, AgentAction action, String pageUrl, String observationId, String reason) {
        return forAction(tool, action, pageUrl, observationId, reason, false, "");
    }

    public static ApprovalRequest forAction(AgentTool tool, AgentAction action, String pageUrl, String observationId,
                                            String reason, boolean outOfScopeApproval, String destinationUrl) {
        return new ApprovalRequest(
                tool == null ? (action == null ? "" : action.tool) : tool.name,
                tool == null ? RiskLevel.HIGH : tool.riskLevel,
                action == null ? Collections.emptyMap() : action.args,
                pageUrl,
                observationId,
                reason,
                outOfScopeApproval,
                destinationUrl,
                System.currentTimeMillis(),
                DEFAULT_TTL_MS
        );
    }

    public boolean isExpired(long nowMs) {
        return expiresAtMs > 0L && nowMs > expiresAtMs;
    }

    /**
     * Revalidates that the pending approval still matches the exact action and current page state.
     */
    public boolean matches(AgentTool tool, AgentAction action, String currentPageUrl, String currentObservationId) {
        return matches(tool, action, currentPageUrl, currentObservationId, "", System.currentTimeMillis());
    }

    public boolean matches(AgentTool tool, AgentAction action, String currentPageUrl,
                           String currentObservationId, String resolvedDestinationUrl, long nowMs) {
        if (tool == null || action == null) return false;
        if (isExpired(nowMs)) return false;
        if (!toolName.equals(tool.name) || !toolName.equals(action.tool)) return false;
        if (riskLevel != tool.riskLevel) return false;

        TreeMap<String, String> candidateArgs = new TreeMap<>();
        for (Map.Entry<String, String> e : action.args.entrySet()) {
            if (e.getKey() != null) {
                candidateArgs.put(e.getKey().trim(), e.getValue() == null ? "" : e.getValue());
            }
        }
        if (!normalizedArgs.equals(candidateArgs)) return false;

        String nowPage = currentPageUrl == null ? "" : currentPageUrl.trim();
        if (!pageUrl.equals(nowPage)) return false;

        String urlArg = candidateArgs.get("url");
        String nowDest = (resolvedDestinationUrl != null && !resolvedDestinationUrl.trim().isEmpty())
            ? resolvedDestinationUrl.trim()
            : ((urlArg != null && !urlArg.trim().isEmpty()) ? urlArg.trim() : nowPage);
        if (!destinationUrl.equals(nowDest)) return false;

        String nowHost = PrivacyEngine.hostOf(nowDest);
        if (!destinationHost.equals(nowHost)) return false;

        if (requiresObservationBinding) {
            String nowObs = currentObservationId == null ? "" : currentObservationId.trim();
            if (!observationId.equals(nowObs)) return false;
        }
        return true;
    }

    public String fingerprint() {
        return toolName + "|" + destinationHost + "|" + destinationUrl + "|" + pageUrl + "|" + observationId + "|" + outOfScopeApproval + "|" + normalizedArgs;
    }
}
