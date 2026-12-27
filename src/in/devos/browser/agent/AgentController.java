package in.devos.browser.agent;

/**
 * Orchestrates: Goal -> Planner -> PermissionGateway -> Approval -> Executor -> Memory -> Report.
 * Fully decoupled from Android UI so it can be unit-tested deterministically on JVM.
 */
public final class AgentController {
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

                if (decision.verdict == PermissionGateway.Verdict.REQUIRE_APPROVAL) {
                    notifyStep(step + 1, "Awaiting approval for " + action.tool);
                    boolean ok = approval != null && approval.requestApproval(tool, action, decision.reason);
                    if (!ok) {
                        audit.record(action.tool, riskName, "REJECTED", "User denied approval");
                        memory.recordAction(action, "REJECTED BY USER");
                        step++;
                        continue;
                    }
                    audit.record(action.tool, riskName, "APPROVED", decision.reason);
                } else {
                    audit.record(action.tool, riskName, "ALLOW", decision.reason);
                }

                if (token.isCancelled()) {
                    return new Result("cancelled", "Task cancelled.", step, memory);
                }
                notifyStep(step + 1, "Running " + action.tool + "…");
                String output = executor.execute(action, memory);
                memory.recordAction(action, output);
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

    private void notifyStep(int step, String msg) {
        if (listener != null) listener.onStep(step, msg);
    }
}
