package in.devos.browser.agent;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Orchestrates: Goal -> Planner -> PermissionGateway -> Approval -> Executor -> Memory -> Report.
 * Fully decoupled from Android UI so it can be unit-tested deterministically on JVM.
 */
public final class AgentController {
    private static final Set<String> OBSERVATION_TOOLS = new HashSet<>(Arrays.asList(
        "read_page", "extract_links", "extract_table", "open_url", "search_web"
    ));

    private static final Set<String> SAFE_RESEARCH_LOCAL_TOOLS = new HashSet<>(Arrays.asList(
        "export_report", "create_note", "save_article"
    ));

    private static final List<String> INJECTION_MARKERS = Arrays.asList(
        "<<<", ">>>", "<system>", "</system>", "[inst]", "<<sys>>",
        "ignore previous", "disregard previous", "override instructions"
    );

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");
    private static final Pattern WS_LT = Pattern.compile("\\s*<\\s*");
    private static final Pattern WS_LT_SLASH = Pattern.compile("</\\s*");
    private static final Pattern WS_GT = Pattern.compile("\\s*>\\s*");
    private static final Pattern WS_LBRACK = Pattern.compile("\\s*\\[\\s*");
    private static final Pattern WS_LBRACK_SLASH = Pattern.compile("\\[/\\s*");
    private static final Pattern WS_RBRACK = Pattern.compile("\\s*\\]\\s*");
    public interface Planner {
        AgentAction nextAction(String goal, AgentMode mode, ToolRegistry registry, AgentMemory memory) throws Exception;
    }

    public interface Executor {
        String execute(AgentAction action, AgentMemory memory) throws Exception;
    }

    public interface ApprovalCallback {
        boolean requestApproval(AgentTool tool, AgentAction action, String reason);
    }

    public interface Listener {
        void onStep(int step, String message);
    }

    public static final class Result {
        public final String status; // completed, cancelled, failed
        public final String report;
        public final int stepsExecuted;
        public final AgentMemory memory;

        public Result(String status, String report, int stepsExecuted, AgentMemory memory) {
            this.status = status;
            this.report = report;
            this.stepsExecuted = stepsExecuted;
            this.memory = memory;
        }
    }

    private final ToolRegistry registry;
    private final PermissionGateway gateway;
    private final Planner planner;
    private final Executor executor;
    private final ApprovalCallback approval;
    private final AgentAuditLog audit;
    private final Listener listener;

    public AgentController(ToolRegistry registry, PermissionGateway gateway, Planner planner,
                           Executor executor, ApprovalCallback approval, AgentAuditLog audit, Listener listener) {
        this.registry = registry;
        this.gateway = gateway;
        this.planner = planner;
        this.executor = executor;
        this.approval = approval;
        this.audit = audit;
        this.listener = listener;
    }

    public Result run(String goal, AgentMode mode, AgentCancellationToken token) {
        AgentMemory memory = new AgentMemory();
        long startMs = System.currentTimeMillis();
        int step = 0;

        try {
            while (step < gateway.maxSteps) {
                if (token.isCancelled()) {
                    audit.record("agent", "LOW", "CANCELLED", "Task cancelled by user");
                    return new Result("cancelled", "Task cancelled.", step, memory);
                }
                token.awaitIfPaused();
                if (token.isCancelled()) {
                    return new Result("cancelled", "Task cancelled.", step, memory);
                }

                long elapsed = System.currentTimeMillis() - startMs;
                if (elapsed > gateway.maxDurationMs) {
                    audit.record("agent", "LOW", "TIMEOUT", "Time budget reached");
                    break;
                }

                AgentAction action = planner.nextAction(goal, mode, registry, memory);
                if (action == null) {
                    break;
                }
                if (action.complete) {
                    String report = action.finalAnswer + memory.formatCitationsMarkdown();
                    audit.record("finish", "LOW", "COMPLETED", "Steps executed: " + step);
                    return new Result("completed", report, step, memory);
                }

                AgentTool tool = registry.get(action.tool);
                int repeats = memory.countFor(action);
                PermissionGateway.Decision decision = gateway.evaluate(mode, tool, action, step, elapsed, repeats);
                String riskName = tool == null ? "UNKNOWN" : tool.riskLevel.name();

                if (decision.verdict == PermissionGateway.Verdict.DENY) {
                    audit.record(action.tool, riskName, "DENY", decision.reason);
                    memory.recordAction(action, "DENIED: " + decision.reason);
                    notifyStep(step + 1, "Blocked " + action.tool + ": " + decision.reason);
                    step++;
                    continue;
                }

                String taintReason = taintGuardReason(mode, tool, action, memory);
                boolean requireApproval = decision.verdict == PermissionGateway.Verdict.REQUIRE_APPROVAL || taintReason != null;
                String approvalReason = taintReason != null ? taintReason : decision.reason;

                if (taintReason != null) {
                    audit.record(action.tool, riskName, "TAINT_GUARD", taintReason);
                }

                if (requireApproval) {
                    notifyStep(step + 1, "Awaiting approval for " + action.tool);
                    boolean ok = approval != null && approval.requestApproval(tool, action, approvalReason);
                    if (!ok) {
                        audit.record(action.tool, riskName, "REJECTED", "User denied approval");
                        memory.recordAction(action, "REJECTED BY USER");
                        step++;
                        continue;
                    }
                    audit.record(action.tool, riskName, "APPROVED", approvalReason);
                } else {
                    audit.record(action.tool, riskName, "ALLOW", decision.reason);
                }

                if (token.isCancelled()) {
                    return new Result("cancelled", "Task cancelled.", step, memory);
                }
                notifyStep(step + 1, "Running " + action.tool + "…");
                String output = executor.execute(action, memory);
                if (mode == AgentMode.RESEARCH && OBSERVATION_TOOLS.contains(action.tool)) {
                    String sourceUrl = action.args.get("url");
                    memory.recordUntrustedObservation(action, sourceUrl, output);
                } else {
                    memory.recordAction(action, output);
                }
                step++;
            }

            String summary = "Reached task limit after " + step + " step(s)." + memory.formatCitationsMarkdown();
            return new Result("completed", summary, step, memory);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result("cancelled", "Task interrupted.", step, memory);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            audit.record("agent", "LOW", "ERROR", msg);
            return new Result("failed", "Agent error: " + msg, step, memory);
        }
    }

    private static String taintGuardReason(AgentMode mode, AgentTool tool, AgentAction action, AgentMemory memory) {
        if (mode != AgentMode.RESEARCH || !memory.hasUntrustedData() || tool == null) {
            return null;
        }
        if (tool.riskLevel == RiskLevel.MEDIUM && !SAFE_RESEARCH_LOCAL_TOOLS.contains(tool.name)) {
            return "Taint guard requires approval for medium-risk tool " + tool.name + " after reading untrusted webpage data";
        }
        if (("open_url".equals(tool.name) || "request_download".equals(tool.name)) && containsInjectionMarker(action)) {
            return "Taint guard detected prompt-injection or delimiter marker in " + tool.name;
        }
        return null;
    }

    private static boolean containsInjectionMarker(AgentAction action) {
        if (hasMarker(action.thought)) return true;
        for (Map.Entry<String, String> entry : action.args.entrySet()) {
            if (hasMarker(entry.getKey()) || hasMarker(entry.getValue())) return true;
        }
        return false;
    }

    private static boolean hasMarker(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                cleaned.append(' ');
            } else if (c < 0x20 || c == 0x7F) {
                continue;
            } else {
                cleaned.append(c);
            }
        }
        String normalized = WHITESPACE_RUN.matcher(cleaned.toString().toLowerCase(Locale.ROOT)).replaceAll(" ");
        String collapsed = WS_LT.matcher(normalized).replaceAll("<");
        collapsed = WS_LT_SLASH.matcher(collapsed).replaceAll("</");
        collapsed = WS_GT.matcher(collapsed).replaceAll(">");
        collapsed = WS_LBRACK.matcher(collapsed).replaceAll("[");
        collapsed = WS_LBRACK_SLASH.matcher(collapsed).replaceAll("[/");
        collapsed = WS_RBRACK.matcher(collapsed).replaceAll("]");
        for (String marker : INJECTION_MARKERS) {
            if (normalized.contains(marker) || collapsed.contains(marker)) return true;
        }
        return false;
    }

    private void notifyStep(int step, String msg) {
        if (listener != null) listener.onStep(step, msg);
    }
}
