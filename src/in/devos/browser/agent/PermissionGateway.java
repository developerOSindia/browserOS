package in.devos.browser.agent;

import in.devos.browser.privacy.PinnedHttpsClient;
import in.devos.browser.privacy.PrivacyEngine;
import java.io.IOException;
import java.util.*;

/**
 * Deterministic security gateway enforced OUTSIDE the AI model.
 *
 * Domain scope semantics:
 * - {@code allowedDomains == null}: unrestricted public HTTPS access.
 * - {@code allowedDomains != null} (including an empty set): restricted mode.
 *   An explicitly empty restricted allowlist FAILS CLOSED and denies/asks on every host.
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
        public final boolean outOfScope;
        public final String destinationUrl;

        public Decision(Verdict verdict, String reason) {
            this(verdict, reason, false, "");
        }

        public Decision(Verdict verdict, String reason, boolean outOfScope, String destinationUrl) {
            this.verdict = verdict;
            this.reason = reason;
            this.outOfScope = outOfScope;
            this.destinationUrl = destinationUrl == null ? "" : destinationUrl;
        }
    }

    public static final class DomainParseResult {
        public final Set<String> validDomains;
        public final List<String> invalidEntries;

        public DomainParseResult(Set<String> validDomains, List<String> invalidEntries) {
            this.validDomains = Collections.unmodifiableSet(new LinkedHashSet<>(validDomains));
            this.invalidEntries = Collections.unmodifiableList(new ArrayList<>(invalidEntries));
        }

        public boolean hasErrors() {
            return !invalidEntries.isEmpty();
        }
    }

    public interface HostSafetyChecker {
        boolean isPublicHost(String host);
    }

    public static final Set<String> PAGE_SCOPED_TOOLS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "read_page", "observe_dom", "extract_links", "extract_table",
        "click_element", "fill_form_field", "submit_form", "save_article",
        "compare_pages", "summarize_content", "scroll_page"
    )));

    public final int maxSteps;
    public final long maxDurationMs;
    public final int maxRepeatPerAction;
    public final int maxRetriesPerStep;
    public final int maxOutputChars;
    private final boolean restrictDomains;
    private final Set<String> allowedDomains;
    private final boolean hasHardDomainRestriction;
    private final Set<String> hardAllowedDomains;
    private final boolean restrictTools;
    private final Set<String> allowedTools;
    private final HostSafetyChecker hostSafetyChecker;
    private final boolean denyOutOfScope;

    public PermissionGateway(int maxSteps, long maxDurationMs, int maxRepeatPerAction, Set<String> allowedDomains) {
        this(maxSteps, maxDurationMs, maxRepeatPerAction, allowedDomains, null, 1, 6000, null, false);
    }

    public PermissionGateway(
            int maxSteps,
            long maxDurationMs,
            int maxRepeatPerAction,
            Set<String> allowedDomains,
            Set<String> allowedTools,
            int maxRetriesPerStep,
            int maxOutputChars,
            HostSafetyChecker hostSafetyChecker
    ) {
        this(maxSteps, maxDurationMs, maxRepeatPerAction, allowedDomains, allowedTools,
            maxRetriesPerStep, maxOutputChars, hostSafetyChecker, false);
    }

    public PermissionGateway(
            int maxSteps,
            long maxDurationMs,
            int maxRepeatPerAction,
            Set<String> allowedDomains,
            Set<String> allowedTools,
            int maxRetriesPerStep,
            int maxOutputChars,
            HostSafetyChecker hostSafetyChecker,
            boolean denyOutOfScope
    ) {
        this(maxSteps, maxDurationMs, maxRepeatPerAction, allowedDomains, null,
            allowedTools, maxRetriesPerStep, maxOutputChars, hostSafetyChecker, denyOutOfScope);
    }

    public PermissionGateway(
            int maxSteps,
            long maxDurationMs,
            int maxRepeatPerAction,
            Set<String> allowedDomains,
            Set<String> hardAllowedDomains,
            Set<String> allowedTools,
            int maxRetriesPerStep,
            int maxOutputChars,
            HostSafetyChecker hostSafetyChecker,
            boolean denyOutOfScope
    ) {
        this.maxSteps = Math.max(1, maxSteps);
        this.maxDurationMs = Math.max(5_000L, maxDurationMs);
        this.maxRepeatPerAction = Math.max(1, maxRepeatPerAction);
        this.maxRetriesPerStep = Math.max(0, Math.min(maxRetriesPerStep, 3));
        this.maxOutputChars = Math.max(500, Math.min(maxOutputChars, 20_000));
        this.restrictDomains = allowedDomains != null;
        this.allowedDomains = allowedDomains == null ? Collections.emptySet() : normalizeDomainSet(allowedDomains);
        this.hasHardDomainRestriction = hardAllowedDomains != null;
        this.hardAllowedDomains = hardAllowedDomains == null ? Collections.emptySet() : normalizeDomainSet(hardAllowedDomains);
        this.restrictTools = allowedTools != null;
        this.allowedTools = allowedTools == null ? Collections.emptySet() : normalizeToolSet(allowedTools);
        this.hostSafetyChecker = hostSafetyChecker;
        this.denyOutOfScope = denyOutOfScope;
    }

    public static PermissionGateway defaultFor(AgentMode mode) {
        if (mode == AgentMode.RESEARCH) {
            return new PermissionGateway(12, 180_000L, 2, null, null, 1, 6000, null, false);
        }
        if (mode == AgentMode.COPILOT) {
            return new PermissionGateway(8, 120_000L, 2, null, null, 1, 6000, null, false);
        }
        if (mode == AgentMode.SCHEDULED) {
            return new PermissionGateway(6, 90_000L, 1, null, null, 1, 4000, null, true);
        }
        return new PermissionGateway(1, 30_000L, 1, null, Collections.emptySet(), 0, 4000, null, true);
    }

    /** True when the user selected restricted domain mode (including an explicitly empty allowlist). */
    public boolean isDomainRestricted() { return restrictDomains; }

    /** True when a non-overridable bot/handoff domain restriction is active. */
    public boolean hasHardDomainRestriction() { return hasHardDomainRestriction; }

    /** True when tool access is restricted to an explicit set (possibly empty = fail-closed). */
    public boolean isToolRestricted() { return restrictTools; }

    /** Returns normalized domains when restricted, or an empty set when unrestricted or empty-restricted. Check {@link #isDomainRestricted()}. */
    public Set<String> allowedDomains() { return Collections.unmodifiableSet(allowedDomains); }

    /** Returns null when unrestricted, or an immutable normalized set (possibly empty = fail-closed) when restricted. */
    public Set<String> allowedDomainsOrNull() {
        return restrictDomains ? Collections.unmodifiableSet(allowedDomains) : null;
    }

    /** Returns null when no non-overridable restriction applies, or an immutable set when restricted. */
    public Set<String> hardAllowedDomainsOrNull() {
        return hasHardDomainRestriction ? Collections.unmodifiableSet(hardAllowedDomains) : null;
    }

    public Set<String> allowedTools() { return Collections.unmodifiableSet(allowedTools); }
    public boolean denyOutOfScope() { return denyOutOfScope; }

    public PermissionGateway withHardDomains(Set<String> hardDomains) {
        return new PermissionGateway(maxSteps, maxDurationMs, maxRepeatPerAction, allowedDomainsOrNull(), hardDomains,
            restrictTools ? allowedTools : null, maxRetriesPerStep, maxOutputChars, hostSafetyChecker, denyOutOfScope);
    }

    public PermissionGateway withScope(Set<String> domains, Set<String> tools, HostSafetyChecker checker) {
        return new PermissionGateway(maxSteps, maxDurationMs, maxRepeatPerAction, domains, hardAllowedDomainsOrNull(),
            tools, maxRetriesPerStep, maxOutputChars, checker, denyOutOfScope);
    }

    public PermissionGateway withScope(Set<String> domains, Set<String> tools, HostSafetyChecker checker, boolean denyOutOfScope) {
        return new PermissionGateway(maxSteps, maxDurationMs, maxRepeatPerAction, domains, hardAllowedDomainsOrNull(),
            tools, maxRetriesPerStep, maxOutputChars, checker, denyOutOfScope);
    }

    public boolean isHostInHardScope(String host) {
        if (!hasHardDomainRestriction) return true;
        if (hardAllowedDomains.isEmpty()) return false;
        return isDomainInSet(host, hardAllowedDomains);
    }

    public boolean isHostInScope(String host) {
        if (!isHostInHardScope(host)) return false;
        if (!restrictDomains) return true;
        if (allowedDomains.isEmpty()) return false;
        return isDomainInSet(host, allowedDomains);
    }

    public String describeScope() {
        String dom;
        if (!restrictDomains) {
            dom = "any public HTTPS";
        } else if (allowedDomains.isEmpty()) {
            dom = "NONE (empty allowlist - fail closed)";
        } else {
            dom = String.join(", ", allowedDomains);
        }
        String hard = !hasHardDomainRestriction
            ? ""
            : (hardAllowedDomains.isEmpty()
                ? " [bot/handoff hard-lock: NONE]"
                : " [bot/handoff hard-lock: " + String.join(", ", hardAllowedDomains) + "]");
        String tools = !restrictTools
            ? "all permitted tools"
            : (allowedTools.isEmpty() ? "NONE (fail closed)" : allowedTools.size() + " selected tools");
        return "domains=[" + dom + "]" + hard + " · tools=" + tools + (denyOutOfScope ? " (out-of-scope: DENY)" : " (out-of-scope: ASK)");
    }

    public static boolean resolvesToPublicAddresses(String host) {
        try {
            PinnedHttpsClient.resolveAndVerifyPublic(host, null);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Parses a comma/semicolon/whitespace-separated domain list into normalized valid public domains
     * and rejected malformed entries.
     */
    public static DomainParseResult parseAndValidateDomains(String rawInput) {
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        List<String> invalid = new ArrayList<>();
        if (rawInput == null || rawInput.trim().isEmpty()) {
            return new DomainParseResult(valid, invalid);
        }
        String[] parts = rawInput.split("[,;\\s]+");
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            String norm = normalizeAndValidateDomain(trimmed);
            if (norm == null) {
                invalid.add(trimmed);
            } else {
                valid.add(norm);
            }
        }
        return new DomainParseResult(valid, invalid);
    }

    /**
     * Validates and normalizes a single domain entry for allowlisting.
     * Accepts bare public hostnames (case-insensitive, at most one trailing dot stripped, subdomains allowed)
     * or {@code https://hostname[/]} without userinfo, query, fragment, port, wildcards, or non-ASCII chars.
     * Returns {@code null} for any malformed, insecure ({@code http://}), private/local, or spoofable input.
     */
    public static String normalizeAndValidateDomain(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch <= 0x20 || ch >= 0x7F) return null;
        }
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://")) {
            lower = lower.substring("https://".length());
        } else if (lower.contains("://")) {
            return null;
        }
        if (lower.contains("@") || lower.contains("\\") || lower.contains("?") || lower.contains("#")
                || lower.contains("*")) {
            return null;
        }
        int slash = lower.indexOf('/');
        if (slash >= 0) {
            String rest = lower.substring(slash);
            if (!"/".equals(rest)) return null;
            lower = lower.substring(0, slash);
        }
        if (lower.contains(":")) return null;
        if (lower.startsWith(".")) return null;
        if (lower.endsWith(".")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        if (lower.isEmpty() || lower.endsWith(".") || lower.length() > 253) return null;
        if (lower.contains("..")) return null;
        if (PrivacyEngine.isPrivateOrLocalHost(lower)) return null;

        // Public IPv4 literal: allow exact match only if valid dotted quad and public
        if (isDottedIpv4(lower)) {
            return isValidPublicIpv4(lower) ? lower : null;
        }

        String[] labels = lower.split("\\.");
        if (labels.length < 2) return null;
        for (String label : labels) {
            if (label.isEmpty() || label.length() > 63) return null;
            if (!label.matches("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")) return null;
        }
        // Reject all-numeric TLD (catches obfuscated numeric IPv4 forms)
        if (labels[labels.length - 1].matches("^\\d+$")) return null;
        return lower;
    }

    public static boolean isDottedIpv4(String h) {
        return h != null && h.matches("^\\d{1,3}(?:\\.\\d{1,3}){3}$");
    }

    private static boolean isValidPublicIpv4(String h) {
        String[] octs = h.split("\\.");
        if (octs.length != 4) return false;
        for (String oct : octs) {
            try {
                int v = Integer.parseInt(oct);
                if (v < 0 || v > 255) return false;
                if (oct.length() > 1 && oct.startsWith("0")) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return !PrivacyEngine.isPrivateOrLocalHost(h);
    }

    public Decision evaluate(AgentMode mode, AgentTool tool, AgentAction action,
                             int stepIndex, long elapsedMs, int repeatCount) {
        return evaluate(mode, tool, action, stepIndex, elapsedMs, repeatCount, "", "");
    }

    public Decision evaluate(AgentMode mode, AgentTool tool, AgentAction action,
                             int stepIndex, long elapsedMs, int repeatCount, String currentPageUrl) {
        return evaluate(mode, tool, action, stepIndex, elapsedMs, repeatCount, currentPageUrl, "");
    }

    /**
     * Evaluates a tool action against budgets, tool allowlist, SSRF/DNS checks, domain scope,
     * and risk level. {@code resolvedActionUrl} supplies the real destination URL for tools like
     * {@code search_web} whose destination comes from the configured search engine instead of {@code args.url}.
     */
    public Decision evaluate(AgentMode mode, AgentTool tool, AgentAction action,
                             int stepIndex, long elapsedMs, int repeatCount,
                             String currentPageUrl, String resolvedActionUrl) {
        if (tool == null) {
            String name = action == null ? "null" : action.tool;
            return new Decision(Verdict.DENY, "Unknown or disallowed tool: " + name);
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
        if (action == null || !tool.hasRequiredParams(action.args)) {
            return new Decision(Verdict.DENY, "Missing required parameters for " + tool.name);
        }
        if (mode == AgentMode.ASSISTANT) {
            return new Decision(Verdict.DENY, "Assistant mode cannot execute browser tools");
        }
        if (restrictTools && !allowedTools.contains(tool.name.toLowerCase(Locale.ROOT))) {
            return new Decision(Verdict.DENY, "Tool not permitted in task scope: " + tool.name);
        }
        if ("fill_form_field".equals(tool.name) && AgentActionParser.isSensitiveFormField(action.args.get("field"))) {
            return new Decision(Verdict.DENY, "Refused sensitive form field (password/OTP/payment/ID)");
        }

        // Fail closed when restricted mode has an explicitly empty domain allowlist
        boolean isEmptyRestricted = restrictDomains && allowedDomains.isEmpty();
        boolean isEmptyHard = hasHardDomainRestriction && hardAllowedDomains.isEmpty();

        // Validate explicit URL arg or resolved destination URL (e.g. search_web)
        String urlArg = action.args.get("url");
        String effectiveDestUrl = (urlArg != null && !urlArg.trim().isEmpty())
            ? urlArg.trim()
            : (resolvedActionUrl == null ? "" : resolvedActionUrl.trim());
        boolean destOutOfScope = false;
        String scopeReason = "";
        String scopedDestForApproval = "";
        if (!effectiveDestUrl.isEmpty()) {
            if (!PrivacyEngine.isPublicHttpsUrl(effectiveDestUrl)) {
                return new Decision(Verdict.DENY, "Blocked non-public or insecure URL: " + effectiveDestUrl);
            }
            String host = PrivacyEngine.hostOf(effectiveDestUrl);
            if (hostSafetyChecker != null && !hostSafetyChecker.isPublicHost(host)) {
                return new Decision(Verdict.DENY, "Blocked host resolving to private or unverified address: " + host);
            }
            // Non-overridable bot/handoff domain restriction CANNOT be bypassed by one-time approval!
            if (isEmptyHard || (hasHardDomainRestriction && !isDomainInSet(host, hardAllowedDomains))) {
                return new Decision(Verdict.DENY,
                    "Blocked by non-overridable bot/handoff domain scope: " + host,
                    true, effectiveDestUrl);
            }
            if (isEmptyRestricted) {
                return new Decision(Verdict.DENY,
                    "Restricted domain scope has no valid allowed domains (fail-closed): " + host,
                    true, effectiveDestUrl);
            }
            if (restrictDomains && !isDomainInSet(host, allowedDomains)) {
                destOutOfScope = true;
                scopeReason = "Domain outside task scope: " + host;
                scopedDestForApproval = effectiveDestUrl;
            }
        }

        // Enforce task domain scope on ALL page-scoped tools (observation, read, extract, click, fill, submit, save, scroll)
        boolean pageOutOfScope = false;
        if ((restrictDomains || hasHardDomainRestriction) && PAGE_SCOPED_TOOLS.contains(tool.name)) {
            String cleanPage = currentPageUrl == null ? "" : currentPageUrl.trim();
            String pageHost = cleanPage.isEmpty() ? "" : PrivacyEngine.hostOf(cleanPage);
            if (isEmptyHard || (hasHardDomainRestriction && (cleanPage.isEmpty()
                    || !PrivacyEngine.isPublicHttpsUrl(cleanPage) || pageHost.isEmpty()
                    || !isDomainInSet(pageHost, hardAllowedDomains)))) {
                return new Decision(Verdict.DENY,
                    "Blocked by non-overridable bot/handoff domain scope for " + tool.name
                        + (pageHost.isEmpty() ? "" : ": " + pageHost),
                    true, cleanPage);
            }
            if (restrictDomains) {
                if (isEmptyRestricted) {
                    return new Decision(Verdict.DENY,
                        "Restricted domain scope has no valid allowed domains (fail-closed) for " + tool.name,
                        true, cleanPage);
                }
                if (cleanPage.isEmpty()) {
                    pageOutOfScope = true;
                    scopeReason = "No verified active URL for scoped tool: " + tool.name;
                } else if (!PrivacyEngine.isPublicHttpsUrl(cleanPage) || pageHost.isEmpty() || !isDomainInSet(pageHost, allowedDomains)) {
                    pageOutOfScope = true;
                    scopeReason = "Current page outside task domain scope: " + (pageHost.isEmpty() ? cleanPage : pageHost);
                    if (scopedDestForApproval.isEmpty()) scopedDestForApproval = cleanPage;
                }
            }
        }

        if (destOutOfScope || pageOutOfScope) {
            if (denyOutOfScope) {
                return new Decision(Verdict.DENY, scopeReason, true, scopedDestForApproval);
            }
            String combined = tool.riskLevel == RiskLevel.HIGH
                ? scopeReason + " (high-risk action also requires explicit approval)"
                : scopeReason;
            return new Decision(Verdict.REQUIRE_APPROVAL, combined, true, scopedDestForApproval);
        }

        // High-risk actions ALWAYS require explicit user approval
        if (tool.riskLevel == RiskLevel.HIGH) {
            return new Decision(Verdict.REQUIRE_APPROVAL, "High-risk action requires explicit user approval");
        }
        if (mode == AgentMode.COPILOT) {
            return new Decision(Verdict.REQUIRE_APPROVAL, "Copilot mode requests approval before executing " + tool.name);
        }
        if (tool.riskLevel == RiskLevel.LOW) {
            return new Decision(Verdict.ALLOW, "Low-risk read-only tool");
        }
        if (mode == AgentMode.RESEARCH && ("create_note".equals(tool.name) || "export_report".equals(tool.name) || "save_article".equals(tool.name))) {
            return new Decision(Verdict.ALLOW, "Allowed local workspace save within approved research task");
        }
        return new Decision(Verdict.REQUIRE_APPROVAL, "Medium-risk action requires user approval");
    }

    private boolean isDomainInSet(String host, Set<String> domains) {
        if (host == null || host.isEmpty() || domains == null || domains.isEmpty()) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty() || h.endsWith(".") || h.contains("@") || h.contains("/") || h.contains("\\")
                || h.contains(":") || h.contains("..") || h.startsWith(".")) {
            return false;
        }
        for (int i = 0; i < h.length(); i++) {
            char ch = h.charAt(i);
            if (ch <= 0x20 || ch >= 0x7F) return false;
        }
        if (PrivacyEngine.isPrivateOrLocalHost(h)) return false;
        boolean hostIsIp = isDottedIpv4(h);
        for (String allowed : domains) {
            if (allowed.isEmpty()) continue;
            if (isDottedIpv4(allowed)) {
                if (hostIsIp && h.equals(allowed)) return true;
            } else if (!hostIsIp) {
                if (h.equals(allowed) || h.endsWith("." + allowed)) return true;
            }
        }
        return false;
    }

    private static Set<String> normalizeDomainSet(Set<String> input) {
        if (input == null || input.isEmpty()) return Collections.emptySet();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String s : input) {
            if (AgentStudio.DISJOINT_DOMAIN_SENTINEL.equals(s)) continue;
            String norm = normalizeAndValidateDomain(s);
            if (norm != null) out.add(norm);
        }
        return out;
    }

    private static Set<String> normalizeToolSet(Set<String> input) {
        if (input == null || input.isEmpty()) return Collections.emptySet();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String s : input) {
            if (s != null && !s.trim().isEmpty()) {
                String clean = s.trim().toLowerCase(Locale.ROOT);
                if (!AgentStudio.NO_TOOLS_SENTINEL.equals(clean)) {
                    out.add(clean);
                }
            }
        }
        return out;
    }
}
