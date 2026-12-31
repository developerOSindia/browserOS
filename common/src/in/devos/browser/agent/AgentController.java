package in.devos.browser.agent;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Pure-Java autonomous agent runtime orchestrating:
 * QUEUED -> RUNNING -> (PAUSED / AWAITING_APPROVAL) -> COMPLETED | FAILED | CANCELLED | TIMED_OUT | STEP_LIMIT_REACHED.
 *
 * Security invariants enforced deterministically outside the AI model:
 * - PermissionGateway checks tool allowlists, budgets, loops, SSRF, DNS checks, and domain scope.
 * - ALL external observations (web, DOM, search, links, tables, MCP) are marked untrusted in every mode.
 * - After any untrusted data is observed, non-local MEDIUM-risk tools ALWAYS require approval (not marker-gated).
 * - Approvals are bound to exact tool, arguments, destination host, page URL, and DOM observation ID,
 *   and revalidated immediately before execution; stale approvals are rejected.
 */
public final class AgentController {
    private static final Set<String> OBSERVATION_TOOLS = new HashSet<>(Arrays.asList(
        "read_page", "observe_dom", "extract_links", "extract_table", "open_url", "open_new_tab", "search_web"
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

    public interface StructuredExecutor {
        ToolResult execute(AgentAction action, AgentMemory memory, AgentCancellationToken token) throws Exception;

        /**
         * Optional overload receiving a single-use {@link ApprovalRequest} when this exact action
         * was explicitly approved (including one-time out-of-scope approval). Implementations MUST
         * NOT expand the persistent task scope based on {@code approvedGrant}.
         */
        default ToolResult execute(AgentAction action, AgentMemory memory, AgentCancellationToken token,
                                   ApprovalRequest approvedGrant) throws Exception {
            return execute(action, memory, token);
        }
    }

    /** Optional hook resolving the real destination URL for tools without {@code args.url} (e.g. {@code search_web}). */
    public interface ActionUrlResolver {
        String resolveDestinationUrl(AgentAction action);
    }

    public interface ApprovalCallback {
        boolean requestApproval(AgentTool tool, AgentAction action, String reason);
    }

    public interface ApprovalHandler {
        boolean requestApproval(ApprovalRequest request, AgentCancellationToken token);
    }

    public interface Listener {
        void onStep(int step, String message);
    }

    public interface StateListener {
        void onState(AgentTaskState state, String detail);
    }

    public static final class PageContext {
        public final String url;
        public final String observationId;

        public PageContext(String url, String observationId) {
            this.url = url == null ? "" : url.trim();
            this.observationId = observationId == null ? "" : observationId.trim();
        }
    }

    public interface PageContextProvider {
        PageContext current();
    }

    public static final class Result {
        public final AgentTaskState state;
        public final String status; // wire name: completed, cancelled, failed, timed_out, step_limit_reached
        public final String report;
        public final int stepsExecuted;
        public final AgentMemory memory;
        public final String stopReason;

        public Result(String status, String report, int stepsExecuted, AgentMemory memory) {
            this(fromWire(status), report, stepsExecuted, memory, "");
        }

        public Result(AgentTaskState state, String report, int stepsExecuted, AgentMemory memory, String stopReason) {
            this.state = state == null ? AgentTaskState.FAILED : state;
            this.status = this.state.wireName();
            this.report = report == null ? "" : report;
            this.stepsExecuted = stepsExecuted;
            this.memory = memory;
            this.stopReason = stopReason == null ? "" : stopReason;
        }

        private static AgentTaskState fromWire(String s) {
            if (s == null) return AgentTaskState.FAILED;
            for (AgentTaskState st : AgentTaskState.values()) {
                if (st.wireName().equalsIgnoreCase(s)) return st;
            }
            return AgentTaskState.FAILED;
        }
    }

    public static final class Builder {
        private ToolRegistry registry;
        private PermissionGateway gateway;
        private Planner planner;
        private StructuredExecutor structuredExecutor;
        private ApprovalHandler approvalHandler;
        private AgentAuditLog audit = new AgentAuditLog(null);
        private Listener listener;
        private StateListener stateListener;
        private PageContextProvider contextProvider = () -> new PageContext("", "");
        private ActionUrlResolver actionUrlResolver = action -> "";
        private int minResearchSources = 1;

        public Builder registry(ToolRegistry registry) { this.registry = registry; return this; }
        public Builder gateway(PermissionGateway gateway) { this.gateway = gateway; return this; }
        public Builder planner(Planner planner) { this.planner = planner; return this; }
        public Builder executor(StructuredExecutor executor) { this.structuredExecutor = executor; return this; }
        public Builder approvalHandler(ApprovalHandler handler) { this.approvalHandler = handler; return this; }
        public Builder audit(AgentAuditLog audit) { this.audit = audit == null ? new AgentAuditLog(null) : audit; return this; }
        public Builder listener(Listener listener) { this.listener = listener; return this; }
        public Builder stateListener(StateListener stateListener) { this.stateListener = stateListener; return this; }
        public Builder contextProvider(PageContextProvider provider) {
            this.contextProvider = provider == null ? () -> new PageContext("", "") : provider;
            return this;
        }
        public Builder actionUrlResolver(ActionUrlResolver resolver) {
            this.actionUrlResolver = resolver == null ? action -> "" : resolver;
            return this;
        }
        public Builder minResearchSources(int minSources) {
            this.minResearchSources = Math.max(1, minSources);
            return this;
        }

        public AgentController build() {
            return new AgentController(registry, gateway, planner, structuredExecutor,
                approvalHandler, audit, listener, stateListener, contextProvider, actionUrlResolver, minResearchSources);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    private final ToolRegistry registry;
    private final PermissionGateway gateway;
    private final Planner planner;
    private final StructuredExecutor executor;
    private final ApprovalHandler approvalHandler;
    private final AgentAuditLog audit;
    private final Listener listener;
    private final StateListener stateListener;
    private final PageContextProvider contextProvider;
    private final ActionUrlResolver actionUrlResolver;
    private final int minResearchSources;

    public AgentController(ToolRegistry registry, PermissionGateway gateway, Planner planner,
                           Executor executor, ApprovalCallback approval, AgentAuditLog audit, Listener listener) {
        this(
            registry,
            gateway,
            planner,
            executor == null ? null : (action, memory, token) -> ToolResult.ok(executor.execute(action, memory)),
            approval == null ? null : (req, token) -> {
                AgentTool tool = registry.get(req.toolName);
                return approval.requestApproval(tool, AgentAction.call(req.toolName, req.normalizedArgs, ""), req.reason);
            },
            audit == null ? new AgentAuditLog(null) : audit,
            listener,
            null,
            () -> new PageContext("", ""),
            action -> "",
            1
        );
    }

    private AgentController(
            ToolRegistry registry,
            PermissionGateway gateway,
            Planner planner,
            StructuredExecutor executor,
            ApprovalHandler approvalHandler,
            AgentAuditLog audit,
            Listener listener,
            StateListener stateListener,
            PageContextProvider contextProvider,
            ActionUrlResolver actionUrlResolver,
            int minResearchSources
    ) {
        this.registry = registry;
        this.gateway = gateway;
        this.planner = planner;
        this.executor = executor;
        this.approvalHandler = approvalHandler;
        this.audit = audit;
        this.listener = listener;
        this.stateListener = stateListener;
        this.contextProvider = contextProvider;
        this.actionUrlResolver = actionUrlResolver == null ? action -> "" : actionUrlResolver;
        this.minResearchSources = Math.max(1, minResearchSources);
    }

    public Result run(String goal, AgentMode mode, AgentCancellationToken token) {
        AgentMemory memory = new AgentMemory();
        long startMs = System.currentTimeMillis();
        int step = 0;
        String normalizedGoal = goal == null ? "" : goal.toLowerCase(Locale.ROOT);
        boolean summarizePage = mode != AgentMode.ASSISTANT && (normalizedGoal.contains("summarize") || normalizedGoal.contains("summarise"))
            && (normalizedGoal.contains("page") || normalizedGoal.contains("tab"));

        emitState(AgentTaskState.QUEUED, "Queued task");
        if (token.isCancelled()) {
            audit.record("agent", "LOW", "CANCELLED", "Task cancelled before start");
            emitState(AgentTaskState.CANCELLED, "Task cancelled");
            return new Result(AgentTaskState.CANCELLED, "Task cancelled.", 0, memory, "Cancelled before start");
        }
        emitState(AgentTaskState.RUNNING, "Starting task");

        try {
            while (step < gateway.maxSteps) {
                if (token.isCancelled()) {
                    audit.record("agent", "LOW", "CANCELLED", "Task cancelled by user");
                    emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                    return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled by user");
                }
                if (token.isPaused()) {
                    emitState(AgentTaskState.PAUSED, "Paused by user");
                }
                token.awaitIfPaused();
                if (token.isCancelled()) {
                    emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                    return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled by user");
                }
                emitState(AgentTaskState.RUNNING, "Planning step " + (step + 1));

                long elapsed = System.currentTimeMillis() - startMs;
                if (elapsed > gateway.maxDurationMs) {
                    audit.record("agent", "LOW", "TIMED_OUT", "Time budget reached");
                    emitState(AgentTaskState.TIMED_OUT, "Time budget exceeded");
                    String msg = "Timed out after " + (elapsed / 1000L) + "s and " + step + " step(s)."
                        + insufficientEvidenceNote(mode, memory)
                        + memory.formatCitationsMarkdown();
                    return new Result(AgentTaskState.TIMED_OUT, msg, step, memory, "Time budget exceeded");
                }

                PageContext summaryContext = summarizePage ? safeContext() : null;
                if (summarizePage && step == 0 && (summaryContext.url == null || summaryContext.url.isEmpty())) {
                    emitState(AgentTaskState.FAILED, "No active page");
                    return new Result(AgentTaskState.FAILED, "Open a webpage before asking for a page summary.", 0, memory, "No active page");
                }
                AgentAction action = summarizePage && step == 0
                    ? AgentAction.call("read_page", Collections.emptyMap(), "Read the page before summarizing")
                    : planner.nextAction(goal, mode, registry, memory);
                if (token.isCancelled()) {
                    audit.record("agent", "LOW", "CANCELLED", "Task cancelled during planning");
                    emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                    return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled during planning");
                }
                if (action == null) {
                    audit.record("agent", "LOW", "FAILED", "Planner returned no action");
                    emitState(AgentTaskState.FAILED, "Planner returned no action");
                    return new Result(AgentTaskState.FAILED, "Planner returned no action." + memory.formatCitationsMarkdown(), step, memory, "No planner action");
                }
                // Small local models sometimes emit a tool call as plain text.
                // Route this known read-only request through the normal permission gate.
                if (summarizePage && !memory.citations().isEmpty() &&
                        ((!action.complete && ("tool".equalsIgnoreCase(action.tool) || "summary_content".equalsIgnoreCase(action.tool)))
                        || (action.complete && (action.finalAnswer.trim().matches("(?i)(?:summary_content|summarize_content|tool)\\s*\\(.*")
                        || action.finalAnswer.trim().startsWith("{"))))) {
                    action = AgentAction.call("summarize_content", Collections.emptyMap(), "Summarize the collected page");
                }
                if (action.complete) {
                    String answer = AgentActionParser.stripThinkTags(action.finalAnswer);
                    if (summarizePage && memory.citations().isEmpty()) {
                        emitState(AgentTaskState.FAILED, "Page could not be read");
                        return new Result(AgentTaskState.FAILED, "Could not read the page, so no summary was produced.", step, memory, "Page could not be read");
                    }
                    String lowerAnswer = answer.toLowerCase(Locale.ROOT);
                    if (summarizePage && (answer.trim().isEmpty() || lowerAnswer.startsWith("denied:") || lowerAnswer.contains("-> denied:")
                            || lowerAnswer.contains("not suitable for summariz") || lowerAnswer.contains("cannot summarize")
                            || lowerAnswer.contains("unable to summarize"))) {
                        AgentMemory.Citation source = memory.citations().iterator().next();
                        emitState(AgentTaskState.FAILED, "Model could not summarize the page");
                        return new Result(AgentTaskState.FAILED,
                            "The model could not produce a summary. Page extract:\n\n" + source.excerpt
                                + memory.formatCitationsMarkdown(), step, memory, "Model could not summarize the page");
                    }
                    String report = answer + insufficientEvidenceNote(mode, memory) + memory.formatCitationsMarkdown();
                    audit.record("finish", "LOW", "COMPLETED", "Steps executed: " + step);
                    emitState(AgentTaskState.COMPLETED, "Completed");
                    return new Result(AgentTaskState.COMPLETED, report, step, memory, "");
                }

                AgentTool tool = registry.get(action.tool);
                PageContext preCtx = safeContext();
                String preResolvedUrl = safeResolveUrl(action);
                int repeats = memory.countFor(action, preCtx.url);
                elapsed = System.currentTimeMillis() - startMs;
                PermissionGateway.Decision decision = gateway.evaluate(
                    mode, tool, action, step, elapsed, repeats, preCtx.url, preResolvedUrl);
                String riskName = tool == null ? "UNKNOWN" : tool.riskLevel.name();

                if (decision.verdict == PermissionGateway.Verdict.DENY) {
                    audit.record(action.tool, riskName, "DENY", decision.reason);
                    memory.recordActionOnPage(action, "DENIED: " + decision.reason, preCtx.url);
                    notifyStep(step + 1, "Blocked " + action.tool + ": " + decision.reason);
                    step++;
                    continue;
                }

                // Deterministic untrusted-data policy across ALL modes (not gated on regex marker checks)
                String taintReason = taintGuardReason(mode, tool, action, memory);
                boolean requireApproval = decision.verdict == PermissionGateway.Verdict.REQUIRE_APPROVAL || taintReason != null;
                String approvalReason = decision.verdict == PermissionGateway.Verdict.REQUIRE_APPROVAL && decision.outOfScope
                    ? decision.reason
                    : (taintReason != null ? taintReason : decision.reason);

                if (taintReason != null) {
                    audit.record(action.tool, riskName, "TAINT_GUARD", taintReason);
                }

                ApprovalRequest approvedGrant = null;
                if (requireApproval) {
                    ApprovalRequest req = ApprovalRequest.forAction(
                        tool, action, preCtx.url, preCtx.observationId, approvalReason,
                        decision.outOfScope, decision.destinationUrl.isEmpty() ? preResolvedUrl : decision.destinationUrl);
                    emitState(AgentTaskState.AWAITING_APPROVAL, "Awaiting approval for " + tool.name);
                    notifyStep(step + 1, "Awaiting approval for " + tool.name);
                    boolean ok = approvalHandler != null && approvalHandler.requestApproval(req, token);
                    if (token.isCancelled()) {
                        audit.record(tool.name, riskName, "CANCELLED", "Cancelled while awaiting approval");
                        emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                        return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled during approval");
                    }
                    if (!ok) {
                        audit.record(tool.name, riskName, "REJECTED", "User denied approval");
                        memory.recordActionOnPage(action, "REJECTED BY USER", preCtx.url);
                        step++;
                        continue;
                    }
                    // Revalidate approval binding, expiry, destination, page state & gateway rules immediately prior to execution
                    PageContext postCtx = safeContext();
                    String postResolvedUrl = safeResolveUrl(action);
                    long postNow = System.currentTimeMillis();
                    long postElapsed = postNow - startMs;
                    boolean bindingValid = req.matches(tool, action, postCtx.url, postCtx.observationId, postResolvedUrl, postNow);
                    PermissionGateway.Decision recheck = gateway.evaluate(
                        mode, tool, action, step, postElapsed, memory.countFor(action, postCtx.url), postCtx.url, postResolvedUrl);
                    if (!bindingValid || recheck.verdict == PermissionGateway.Verdict.DENY) {
                        String why = req.isExpired(postNow)
                            ? "Approval expired before execution"
                            : (!bindingValid
                                ? "Page state, destination, or action details changed while awaiting approval"
                                : recheck.reason);
                        audit.record(tool.name, riskName, "APPROVAL_STALE", why);
                        memory.recordActionOnPage(action, "DENIED: Approval invalidated (" + why + ")",
                            postCtx.url.isEmpty() ? preCtx.url : postCtx.url);
                        notifyStep(step + 1, "Approval invalidated for " + tool.name + ": " + why);
                        step++;
                        continue;
                    }
                    approvedGrant = req;
                    if (req.outOfScopeApproval) {
                        audit.record(tool.name, riskName, "ONE_TIME_APPROVAL",
                            "Approved single action/destination only (task scope unchanged): " + req.destinationUrl);
                    } else {
                        audit.record(tool.name, riskName, "APPROVED", approvalReason);
                    }
                    emitState(AgentTaskState.RUNNING, "Approved " + tool.name);
                } else {
                    audit.record(tool.name, riskName, "ALLOW", decision.reason);
                }

                if (token.isCancelled()) {
                    emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                    return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled before execution");
                }

                // Approval can take longer than the task budget. Never start a new
                // browser action after that budget has expired.
                elapsed = System.currentTimeMillis() - startMs;
                if (elapsed > gateway.maxDurationMs) {
                    audit.record(tool.name, riskName, "TIMED_OUT", "Time budget reached before execution");
                    emitState(AgentTaskState.TIMED_OUT, "Time budget exceeded");
                    return new Result(AgentTaskState.TIMED_OUT,
                        "Timed out after " + (elapsed / 1000L) + "s and " + step + " step(s)."
                            + insufficientEvidenceNote(mode, memory) + memory.formatCitationsMarkdown(),
                        step, memory, "Time budget exceeded before execution");
                }

                notifyStep(step + 1, conciseActionLabel(tool, action));
                ToolResult outcome = executeWithRetry(tool, action, memory, token, approvedGrant);

                if (token.isCancelled()) {
                    emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                    return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled during execution");
                }

                if (summarizePage && "summarize_content".equals(tool.name)
                        && outcome.status == ToolResult.Status.OK && !outcome.message.trim().isEmpty()
                        && !memory.citations().isEmpty()) {
                    emitState(AgentTaskState.COMPLETED, "Extractive summary completed");
                    return new Result(AgentTaskState.COMPLETED, "Extractive summary:\n\n" + outcome.message
                        + memory.formatCitationsMarkdown(), step + 1, memory, "");
                }

                boolean treatUntrusted = outcome.untrusted
                    || OBSERVATION_TOOLS.contains(tool.name)
                    || tool.name.startsWith("mcp_");

                if (outcome.status == ToolResult.Status.PAUSED_FOR_USER) {
                    audit.record(tool.name, riskName, "PAUSED_FOR_USER", outcome.pauseReason + ": " + outcome.message);
                    memory.recordUntrustedToolOutputOnPage(action, "pause", outcome.url, outcome.title, outcome.message, preCtx.url);
                    token.setPaused(true);
                    emitState(AgentTaskState.PAUSED, outcome.message);
                    notifyStep(step + 1, outcome.message);
                    token.awaitIfPaused();
                    if (token.isCancelled()) {
                        emitState(AgentTaskState.CANCELLED, "Cancelled by user");
                        return new Result(AgentTaskState.CANCELLED, "Task cancelled." + memory.formatCitationsMarkdown(), step, memory, "Cancelled while paused");
                    }
                    step++;
                    continue;
                }

                if (outcome.status == ToolResult.Status.OUTCOME_UNKNOWN) {
                    String safeMsg = AgentAuditLog.redactSecrets(outcome.message);
                    audit.record(tool.name, riskName, "OUTCOME_UNKNOWN", safeMsg);
                    emitState(AgentTaskState.OUTCOME_UNKNOWN, safeMsg);
                    String msg = "Outcome unknown; review required — stopped without automatic retry: " + safeMsg
                        + insufficientEvidenceNote(mode, memory)
                        + memory.formatCitationsMarkdown();
                    return new Result(AgentTaskState.OUTCOME_UNKNOWN, msg, step + 1, memory, safeMsg);
                }
                if (outcome.status == ToolResult.Status.UNSUPPORTED) {
                    audit.record(tool.name, riskName, "UNSUPPORTED", outcome.message);
                } else if (outcome.status == ToolResult.Status.DENIED) {
                    audit.record(tool.name, riskName, "DENIED", outcome.message);
                } else if (outcome.status == ToolResult.Status.ERROR) {
                    audit.record(tool.name, riskName, "ERROR", outcome.message);
                }

                String boundedMsg = outcome.summaryForHistory();
                if (boundedMsg.length() > gateway.maxOutputChars) {
                    boundedMsg = boundedMsg.substring(0, gateway.maxOutputChars);
                }
                if (treatUntrusted) {
                    String sourceUrl = !outcome.url.isEmpty() ? outcome.url : action.args.get("url");
                    String sourceKind = tool.name.startsWith("mcp_") ? "mcp" : ("search_web".equals(tool.name) ? "search" : "webpage");
                    memory.recordUntrustedToolOutputOnPage(action, sourceKind, sourceUrl, outcome.title, boundedMsg, preCtx.url);
                } else {
                    memory.recordActionOnPage(action, boundedMsg, preCtx.url);
                }
                step++;
            }

            long finalElapsed = System.currentTimeMillis() - startMs;
            if (finalElapsed > gateway.maxDurationMs) {
                audit.record("agent", "LOW", "TIMED_OUT", "Time budget reached");
                emitState(AgentTaskState.TIMED_OUT, "Time budget exceeded");
                String summary = "Timed out after " + (finalElapsed / 1000L) + "s and " + step + " step(s)."
                    + insufficientEvidenceNote(mode, memory)
                    + memory.formatCitationsMarkdown();
                return new Result(AgentTaskState.TIMED_OUT, summary, step, memory, "Time budget exceeded");
            }
            audit.record("agent", "LOW", "STEP_LIMIT_REACHED", "Step limit reached: " + step);
            emitState(AgentTaskState.STEP_LIMIT_REACHED, "Reached step limit (" + gateway.maxSteps + ")");
            String summary = "Reached step limit after " + step + " step(s) without finishing."
                + insufficientEvidenceNote(mode, memory)
                + memory.formatCitationsMarkdown();
            return new Result(AgentTaskState.STEP_LIMIT_REACHED, summary, step, memory, "Step limit reached");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            audit.record("agent", "LOW", "CANCELLED", "Task interrupted");
            emitState(AgentTaskState.CANCELLED, "Task interrupted");
            return new Result(AgentTaskState.CANCELLED, "Task interrupted." + memory.formatCitationsMarkdown(), step, memory, "Interrupted");
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            audit.record("agent", "LOW", "ERROR", msg);
            emitState(AgentTaskState.FAILED, msg);
            return new Result(AgentTaskState.FAILED, "Agent error: " + AgentAuditLog.redactSecrets(msg) + memory.formatCitationsMarkdown(), step, memory, msg);
        }
    }

    private ToolResult executeWithRetry(AgentTool tool, AgentAction action, AgentMemory memory,
                                        AgentCancellationToken token, ApprovalRequest approvedGrant)
            throws InterruptedException {
        if (executor == null) {
            return ToolResult.unsupported("No tool executor is attached.");
        }
        int attempts = 0;
        ToolResult last = null;
        while (attempts <= gateway.maxRetriesPerStep) {
            if (token.isCancelled()) {
                return ToolResult.error("Cancelled", false);
            }
            try {
                last = executor.execute(action, memory, token, approvedGrant);
                if (last == null) {
                    last = ToolResult.error("Executor returned no result for " + tool.name, false);
                }
            } catch (InterruptedException ie) {
                throw ie;
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                last = ToolResult.error("Execution error: " + AgentAuditLog.redactSecrets(msg), false);
            }
            if (last.isOk() || !last.retryable || attempts >= gateway.maxRetriesPerStep) {
                return last;
            }
            attempts++;
            notifyStep(attempts, "Retrying " + tool.name + " (" + attempts + "/" + gateway.maxRetriesPerStep + ")…");
            token.sleepCancellable(350L * attempts);
        }
        return last == null ? ToolResult.error("Unknown execution failure", false) : last;
    }

    private String safeResolveUrl(AgentAction action) {
        try {
            String url = actionUrlResolver.resolveDestinationUrl(action);
            return url == null ? "" : url.trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private PageContext safeContext() {
        try {
            PageContext ctx = contextProvider.current();
            return ctx == null ? new PageContext("", "") : ctx;
        } catch (Exception ignored) {
            return new PageContext("", "");
        }
    }

    private String insufficientEvidenceNote(AgentMode mode, AgentMemory memory) {
        if (mode != AgentMode.RESEARCH) return "";
        StringBuilder sb = new StringBuilder();
        int distinct = memory.distinctSourceHosts().size();
        if (distinct == 0) {
            sb.append("\n\n> Insufficient evidence: no verified public source citations were collected.");
        } else if (distinct < minResearchSources) {
            sb.append("\n\n> Insufficient evidence: collected ")
              .append(distinct).append(" of ").append(minResearchSources)
              .append(" requested distinct public source(s). Do not treat partial findings as fully corroborated.");
        }
        List<String> conflicts = memory.detectPotentialConflicts();
        if (!conflicts.isEmpty()) {
            sb.append("\n\n> Potential source conflict detected:");
            for (String note : conflicts) {
                sb.append("\n> - ").append(note);
            }
        }
        return sb.toString();
    }

    private static String conciseActionLabel(AgentTool tool, AgentAction action) {
        String pretty = tool.name.replace('_', ' ');
        String host = "";
        String u = action.args.get("url");
        if (u != null && !u.isEmpty()) {
            host = " (" + in.devos.browser.privacy.PrivacyEngine.hostOf(u) + ")";
        }
        return "Running " + AgentActionParser.stripThinkTags(pretty) + host + "…";
    }

    private static String taintGuardReason(AgentMode mode, AgentTool tool, AgentAction action, AgentMemory memory) {
        if (!memory.hasUntrustedData() || tool == null) {
            return null;
        }
        if (tool.riskLevel == RiskLevel.MEDIUM && !SAFE_RESEARCH_LOCAL_TOOLS.contains(tool.name)) {
            return "External data was read; explicit approval required for medium-risk tool " + tool.name;
        }
        if (mode == AgentMode.RESEARCH && ("open_url".equals(tool.name) || "open_new_tab".equals(tool.name) || "request_download".equals(tool.name))
                && containsInjectionMarker(action)) {
            return "Defense-in-depth guard paused " + tool.name + " due to instruction-like markers";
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

    private void emitState(AgentTaskState state, String detail) {
        if (stateListener != null) stateListener.onState(state, detail == null ? "" : detail);
    }
}
