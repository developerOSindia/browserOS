package in.devos.browser.automation;

import java.util.*;

/**
 * Declarative automation workflow engine with typed conditions, bounded retries (never
 * retrying ambiguous side-effect failures), durable approval checkpoints bound to exact
 * (workflow, step, action, target, page, obsId), single-use approval consumption, expiry,
 * cancellation, crash recovery classification, and strict rejection of scripts.
 */
public final class WorkflowEngine {

    public enum TriggerType {
        MANUAL, SCHEDULE, WEBSITE_CHANGE, RSS_UPDATE,
        DOWNLOAD_COMPLETE, FILE_EVENT, CHARGING, NETWORK_AVAILABLE
    }

    public enum ActionType {
        OPEN_PAGE, READ_PAGE, EXTRACT_INFO, RUN_AI, CALL_MCP_TOOL,
        SAVE_FILE, CREATE_NOTE, GENERATE_REPORT, NOTIFY, REQUEST_APPROVAL
    }

    public enum Condition {
        ALWAYS,
        IF_PREV_NON_EMPTY,
        IF_PREV_CONTAINS
    }

    public static final int MAX_STEPS = 25;
    public static final int MAX_LOOP_ITERATIONS = 10;
    public static final long DEFAULT_APPROVAL_TTL_MS = 24L * 60L * 60L * 1000L;

    public static final class Step {
        public final String id;
        public final ActionType action;
        public final String target;
        public final boolean requiresApproval;
        public final int maxRetries;
        public final Condition condition;
        public final String conditionValue;

        public Step(String id, ActionType action, String target, boolean requiresApproval, int maxRetries) {
            this(id, action, target, requiresApproval, maxRetries, Condition.ALWAYS, "");
        }

        public Step(String id, ActionType action, String target, boolean requiresApproval,
                    int maxRetries, Condition condition, String conditionValue) {
            this.id = id;
            this.action = action;
            this.target = target == null ? "" : target;
            this.requiresApproval = requiresApproval;
            this.maxRetries = Math.max(0, Math.min(maxRetries, 3));
            this.condition = condition == null ? Condition.ALWAYS : condition;
            this.conditionValue = conditionValue == null ? "" : conditionValue;
        }
    }

    public static final class Workflow {
        public final String id;
        public final String name;
        public final TriggerType trigger;
        public final int intervalMinutes;
        public final List<Step> steps;
        public final Map<String, String> variables;
        public final int maxLoops;

        public Workflow(String id, String name, TriggerType trigger, int intervalMinutes,
                        List<Step> steps, Map<String, String> variables, int maxLoops) {
            this.id = id;
            this.name = name;
            this.trigger = trigger;
            this.intervalMinutes = Math.max(15, intervalMinutes);
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
            this.variables = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
            this.maxLoops = Math.max(1, Math.min(maxLoops, MAX_LOOP_ITERATIONS));
        }
    }

    /** Bound checkpoint persisted while awaiting approval for a specific step. */
    public static final class Checkpoint {
        public final String runId;
        public final String workflowId;
        public final int resumeStepIndex;
        public final String pendingStepId;
        public final String pendingAction;
        public final String pendingTarget;
        public final String pageUrl;
        public final String observationId;
        public final Map<String, String> savedVars;
        public final long createdAtMs;
        public final long expiresAtMs;
        public final String status;

        public Checkpoint(String runId, String workflowId, int resumeStepIndex, String pendingStepId,
                          String pendingAction, String pendingTarget, String pageUrl, String observationId,
                          Map<String, String> savedVars, long createdAtMs, long expiresAtMs, String status) {
            this.runId = runId;
            this.workflowId = workflowId;
            this.resumeStepIndex = Math.max(0, resumeStepIndex);
            this.pendingStepId = pendingStepId == null ? "" : pendingStepId;
            this.pendingAction = pendingAction == null ? "" : pendingAction;
            this.pendingTarget = pendingTarget == null ? "" : pendingTarget;
            this.pageUrl = pageUrl == null ? "" : pageUrl;
            this.observationId = observationId == null ? "" : observationId;
            this.savedVars = Collections.unmodifiableMap(new LinkedHashMap<>(savedVars == null ? Collections.emptyMap() : savedVars));
            this.createdAtMs = createdAtMs;
            this.expiresAtMs = expiresAtMs;
            this.status = status == null ? "pending" : status;
        }

        public boolean isExpired(long nowMs) {
            return expiresAtMs > 0L && nowMs > expiresAtMs;
        }

        public boolean matchesStepAndContext(Workflow wf, Step step, String resolvedTarget,
                                             String currentPageUrl, String currentObsId) {
            if (wf == null || step == null) return false;
            if (!workflowId.equals(wf.id)) return false;
            if (!pendingStepId.equals(step.id)) return false;
            if (!pendingAction.equals(step.action.name())) return false;
            if (!pendingTarget.equals(resolvedTarget)) return false;
            if (!pageUrl.isEmpty() && !pageUrl.equals(currentPageUrl == null ? "" : currentPageUrl.trim())) return false;
            if (!observationId.isEmpty() && !observationId.equals(currentObsId == null ? "" : currentObsId.trim())) return false;
            return true;
        }
    }

    /**
     * Durable execution-phase callback allowing callers to record transitions before and after
     * each step so process death can distinguish "never started" vs "outcome unknown".
     *
     * <p>Implementations MUST return {@code true} only when the transition was durably persisted
     * for the active attempt token (e.g., affected row count == 1). Returning {@code false} or
     * throwing fails closed: a step that has not started will NOT execute, and a step that may
     * have started will transition to {@link RunResult.Status#OUTCOME_UNKNOWN}.</p>
     */
    public interface ExecutionPhaseListener {
        boolean onPhase(String phase, String stepId, String detail);
    }

    /** Minimal pure-Java snapshot of a persisted approval row for race-free claim & recovery. */
    public static final class ApprovalRow {
        public final String id;
        public final String status;
        public final String executionPhase;
        public final String attemptToken;
        public final String outcomeNote;

        public ApprovalRow(String id, String status, String executionPhase, String attemptToken, String outcomeNote) {
            this.id = id == null ? "" : id;
            this.status = status == null ? "" : status;
            this.executionPhase = executionPhase == null ? ApprovalRecovery.PHASE_IDLE : executionPhase;
            this.attemptToken = attemptToken == null ? "" : attemptToken;
            this.outcomeNote = outcomeNote == null ? "" : outcomeNote;
        }
    }

    /** Pure-Java persistence port for atomic CAS approval state transitions. */
    public interface ApprovalStore {
        boolean claimPending(String id, String nextStatus, String phase, String attemptToken, long nowMs);
        boolean updatePhase(String id, String attemptToken, String phase, String note, long nowMs);
        boolean finalizeAttempt(String id, String attemptToken, String nextStatus, String note, long nowMs);
        /** Atomically finalizes {@code id} (matching {@code attemptToken}) and inserts {@code nextPending}. */
        default boolean finalizeAndAdvance(String id, String attemptToken, String nextStatus,
                                           String note, long nowMs, ApprovalRow nextPending) {
            return finalizeAttempt(id, attemptToken, nextStatus, note, nowMs);
        }
        boolean recoverRunning(String id, String expectedAttemptToken, String nextStatus, String nextPhase, String note, long nowMs);
        List<ApprovalRow> listRunning();
    }

    /**
     * Process-level coordinator that prevents the claim-vs-recovery race:
     * an attempt token is registered in {@code activeAttempts} strictly BEFORE the database
     * row transitions from {@code pending} to {@code running}, and removed only in {@code finally}.
     */
    public static final class ApprovalCoordinator {
        private final Set<String> activeAttempts = java.util.concurrent.ConcurrentHashMap.newKeySet();

        public void registerAttempt(String attemptToken) {
            if (attemptToken != null && !attemptToken.isEmpty()) {
                activeAttempts.add(attemptToken);
            }
        }

        public void unregisterAttempt(String attemptToken) {
            if (attemptToken != null && !attemptToken.isEmpty()) {
                activeAttempts.remove(attemptToken);
            }
        }

        public boolean isAttemptActive(String attemptToken) {
            return attemptToken != null && !attemptToken.isEmpty() && activeAttempts.contains(attemptToken);
        }

        /**
         * Registers {@code attemptToken} BEFORE claiming the row in {@code store}. If the claim
         * fails (e.g. duplicate approval click), the token is immediately unregistered.
         */
        public boolean registerAndClaim(ApprovalStore store, String id, String nextStatus, String phase,
                                        String attemptToken, long nowMs) {
            registerAttempt(attemptToken);
            boolean claimed = false;
            try {
                claimed = store.claimPending(id, nextStatus, phase, attemptToken, nowMs);
                return claimed;
            } finally {
                if (!claimed) {
                    unregisterAttempt(attemptToken);
                }
            }
        }

        /**
         * Scans orphaned {@code running} rows and recovers only those whose {@code attemptToken}
         * is NOT currently registered in this process, guarded by atomic token CAS in {@code store}.
         */
        public int recoverInterrupted(ApprovalStore store, long nowMs,
                                      java.util.function.BiConsumer<ApprovalRow, ApprovalRecovery> onRecovered) {
            List<ApprovalRow> stuck = store.listRunning();
            if (stuck == null || stuck.isEmpty()) return 0;
            int count = 0;
            for (ApprovalRow row : stuck) {
                if (isAttemptActive(row.attemptToken)) {
                    continue;
                }
                ApprovalRecovery plan = ApprovalRecovery.classifyInterrupted(row.executionPhase, row.outcomeNote);
                if (store.recoverRunning(row.id, row.attemptToken, plan.nextStatus, plan.nextPhase, plan.note, nowMs)) {
                    count++;
                    if (onRecovered != null) {
                        onRecovered.accept(row, plan);
                    }
                }
            }
            return count;
        }
    }

    /** Pure-Java recovery classifier for rows left stuck in {@code status = "running"}. */
    public static final class ApprovalRecovery {
        public static final String PHASE_IDLE = "idle";
        public static final String PHASE_CLAIMED = "claimed";
        public static final String PHASE_EXECUTING = "executing";
        public static final String PHASE_STEP_COMPLETED = "step_completed";
        public static final String PHASE_ALL_STEPS_COMPLETED = "all_steps_completed";
        public static final String PHASE_FINALIZED = "finalized";

        public final String nextStatus;
        public final String nextPhase;
        public final String note;

        public ApprovalRecovery(String nextStatus, String nextPhase, String note) {
            this.nextStatus = nextStatus;
            this.nextPhase = nextPhase;
            this.note = note;
        }

        public static ApprovalRecovery classifyInterrupted(String executionPhase, String priorNote) {
            String phase = executionPhase == null ? PHASE_IDLE : executionPhase.trim().toLowerCase(Locale.ROOT);
            String extra = (priorNote == null || priorNote.trim().isEmpty()) ? "" : " (" + priorNote.trim() + ")";
            switch (phase) {
                case PHASE_CLAIMED:
                case PHASE_IDLE:
                    return new ApprovalRecovery(
                        "interrupted",
                        PHASE_FINALIZED,
                        "Interrupted before execution started; no action ran. Re-run workflow if still needed." + extra
                    );
                case PHASE_ALL_STEPS_COMPLETED:
                    return new ApprovalRecovery(
                        "completed",
                        PHASE_FINALIZED,
                        "All steps completed before process exited; final status recovered." + extra
                    );
                case PHASE_STEP_COMPLETED:
                    return new ApprovalRecovery(
                        "outcome_unknown",
                        PHASE_FINALIZED,
                        "Outcome unknown; review required. One step finished, but the workflow stopped before finalizing or continuing — do not auto-retry." + extra
                    );
                case PHASE_EXECUTING:
                default:
                    return new ApprovalRecovery(
                        "outcome_unknown",
                        PHASE_FINALIZED,
                        "Outcome unknown; review required. Process stopped during execution; action may have partially completed — do not auto-retry." + extra
                    );
            }
        }
    }

    public static boolean isSideEffecting(ActionType action) {
        if (action == null) return true;
        switch (action) {
            case READ_PAGE:
            case EXTRACT_INFO:
            case RUN_AI:
            case REQUEST_APPROVAL:
                return false;
            case OPEN_PAGE:
            case CALL_MCP_TOOL:
            case SAVE_FILE:
            case CREATE_NOTE:
            case GENERATE_REPORT:
            case NOTIFY:
            default:
                return true;
        }
    }

    public interface StepExecutor {
        String execute(Step step, Map<String, String> vars) throws Exception;
    }

    public interface StepApproval {
        boolean isApproved(Step step, String resolvedTarget);
    }

    public static final class RunResult {
        public enum Status {
            EXECUTED,
            SIMULATED,
            FAILED,
            UNSUPPORTED,
            PENDING_APPROVAL,
            REJECTED,
            EXPIRED,
            CANCELLED,
            STALE,
            INTERRUPTED,
            OUTCOME_UNKNOWN
        }

        public final Status status;
        public final boolean ok;
        public final boolean dryRun;
        public final boolean pausedForApproval;
        public final String message;
        public final List<String> trace;
        public final String pendingStepId;
        public final String pendingAction;
        public final String pendingTarget;
        public final int pendingStepIndex;
        public final Map<String, String> varsSnapshot;

        private RunResult(Status status, boolean dryRun, String message, List<String> trace,
                          String pendingStepId, String pendingAction, String pendingTarget,
                          int pendingStepIndex, Map<String, String> varsSnapshot) {
            this.status = status;
            this.ok = status == Status.EXECUTED || status == Status.SIMULATED;
            this.dryRun = dryRun;
            this.pausedForApproval = status == Status.PENDING_APPROVAL;
            this.message = message;
            this.trace = Collections.unmodifiableList(new ArrayList<>(trace));
            this.pendingStepId = pendingStepId == null ? "" : pendingStepId;
            this.pendingAction = pendingAction == null ? "" : pendingAction;
            this.pendingTarget = pendingTarget == null ? "" : pendingTarget;
            this.pendingStepIndex = pendingStepIndex;
            this.varsSnapshot = Collections.unmodifiableMap(new LinkedHashMap<>(varsSnapshot == null ? Collections.emptyMap() : varsSnapshot));
        }

        public Checkpoint toCheckpoint(String runId, Workflow wf, String pageUrl, String obsId, long nowMs, long ttlMs) {
            if (status != Status.PENDING_APPROVAL) return null;
            return new Checkpoint(runId, wf.id, pendingStepIndex, pendingStepId, pendingAction, pendingTarget,
                pageUrl, obsId, varsSnapshot, nowMs, nowMs + Math.max(60_000L, ttlMs), "pending");
        }
    }

    public static String validate(Workflow wf) {
        if (wf == null) return "Workflow is null";
        if (wf.id == null || wf.id.trim().isEmpty()) return "Workflow ID is required";
        if (wf.name == null || wf.name.trim().isEmpty()) return "Workflow name is required";
        if (wf.steps.isEmpty()) return "Workflow must define at least one step";
        if (wf.steps.size() > MAX_STEPS) return "Workflow exceeds maximum step count (" + MAX_STEPS + ")";
        for (Step s : wf.steps) {
            if (s.action == null) return "Step " + s.id + " has null action";
            String lower = s.target.toLowerCase(Locale.ROOT);
            if (lower.contains("<script") || lower.contains("javascript:") || lower.startsWith("sh ")
                    || lower.startsWith("bash ") || lower.contains("runtime.exec")) {
                return "Step " + s.id + " rejected: executable scripts are not allowed in declarative workflows";
            }
        }
        return null;
    }

    public RunResult run(Workflow wf, boolean dryRun, boolean approvalGranted, StepExecutor executor) {
        return run(wf, dryRun, (step, target) -> approvalGranted, executor);
    }

    public RunResult run(Workflow wf, boolean dryRun, StepApproval stepApproval, StepExecutor executor) {
        return executeFrom(wf, 0, wf == null ? Collections.emptyMap() : wf.variables, dryRun, stepApproval, executor, null, null);
    }

    /**
     * Resumes a workflow at the exact checkpointed step after revalidating expiry, single-use status,
     * workflow/step/action/target binding, and current page context.
     */
    public RunResult resume(
            Workflow wf,
            Checkpoint cp,
            String currentPageUrl,
            String currentObsId,
            boolean approved,
            long nowMs,
            StepExecutor executor
    ) {
        return resume(wf, cp, currentPageUrl, currentObsId, approved, nowMs, executor, null);
    }

    public RunResult resume(
            Workflow wf,
            Checkpoint cp,
            String currentPageUrl,
            String currentObsId,
            boolean approved,
            long nowMs,
            StepExecutor executor,
            ExecutionPhaseListener phaseListener
    ) {
        String err = validate(wf);
        if (err != null) {
            return new RunResult(RunResult.Status.FAILED, false, err, Collections.emptyList(), "", "", "", 0, null);
        }
        if (cp == null) {
            return new RunResult(RunResult.Status.FAILED, false, "Checkpoint is missing.", Collections.emptyList(), "", "", "", 0, null);
        }
        if (!"pending".equalsIgnoreCase(cp.status)) {
            return new RunResult(RunResult.Status.STALE, false,
                "Approval is already " + cp.status + " and cannot be reused.", Collections.emptyList(), "", "", "", cp.resumeStepIndex, cp.savedVars);
        }
        if (cp.isExpired(nowMs)) {
            return new RunResult(RunResult.Status.EXPIRED, false,
                "Approval expired; re-run workflow for fresh review.", Collections.emptyList(), "", "", "", cp.resumeStepIndex, cp.savedVars);
        }
        if (!approved) {
            return new RunResult(RunResult.Status.REJECTED, false,
                "User rejected step " + cp.pendingStepId + ". No action ran.",
                Collections.singletonList("REJECTED: " + cp.pendingStepId), "", "", "", cp.resumeStepIndex, cp.savedVars);
        }
        if (cp.resumeStepIndex < 0 || cp.resumeStepIndex >= wf.steps.size()) {
            return new RunResult(RunResult.Status.STALE, false,
                "Checkpoint step index no longer matches workflow definition.", Collections.emptyList(), "", "", "", cp.resumeStepIndex, cp.savedVars);
        }
        Step step = wf.steps.get(cp.resumeStepIndex);
        String resolvedTarget = interpolate(step.target, cp.savedVars);
        if (!cp.matchesStepAndContext(wf, step, resolvedTarget, currentPageUrl, currentObsId)) {
            return new RunResult(RunResult.Status.STALE, false,
                "Context changed since approval (page, observation, step, or target mismatch); fresh approval required.",
                Collections.singletonList("STALE: " + step.id + " (" + step.action + ")"),
                step.id, step.action.name(), resolvedTarget, cp.resumeStepIndex, cp.savedVars);
        }
        // Single-use approval: authorizes ONLY cp.pendingStepId at cp.resumeStepIndex!
        StepApproval singleUse = (s, t) -> s.id.equals(cp.pendingStepId) && resolvedTarget.equals(t);
        return executeFrom(wf, cp.resumeStepIndex, cp.savedVars, false, singleUse, executor, null, phaseListener);
    }

    private RunResult executeFrom(
            Workflow wf,
            int startIndex,
            Map<String, String> initialVars,
            boolean dryRun,
            StepApproval stepApproval,
            StepExecutor executor,
            java.util.function.BooleanSupplier cancelled,
            ExecutionPhaseListener phaseListener
    ) {
        String err = validate(wf);
        if (err != null) {
            return new RunResult(RunResult.Status.FAILED, dryRun, err, Collections.emptyList(), "", "", "", startIndex, initialVars);
        }
        if (!dryRun && executor == null) {
            List<String> unsupported = new ArrayList<>();
            for (int i = startIndex; i < wf.steps.size(); i++) {
                Step step = wf.steps.get(i);
                unsupported.add("UNSUPPORTED: " + step.id + " " + step.action);
            }
            return new RunResult(RunResult.Status.UNSUPPORTED, false,
                    "Live workflow execution is unavailable. No actions ran.", unsupported, "", "", "", startIndex, initialVars);
        }

        Map<String, String> vars = new LinkedHashMap<>(initialVars == null ? Collections.emptyMap() : initialVars);
        List<String> trace = new ArrayList<>();
        for (int i = startIndex; i < wf.steps.size(); i++) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                trace.add("CANCELLED: before step " + wf.steps.get(i).id);
                return new RunResult(RunResult.Status.CANCELLED, dryRun, "Workflow cancelled.", trace, "", "", "", i, vars);
            }
            Step s = wf.steps.get(i);
            String resolvedTarget = interpolate(s.target, vars);
            String prev = vars.getOrDefault("last_output", "");
            if (!matchesCondition(s, prev)) {
                trace.add("SKIPPED: " + s.id + " " + s.action + " (condition " + s.condition + " not met)");
                continue;
            }
            boolean needsApproval = s.requiresApproval || s.action == ActionType.REQUEST_APPROVAL;
            boolean allowed = !needsApproval || (stepApproval != null && stepApproval.isApproved(s, resolvedTarget));
            if (!allowed) {
                trace.add("PAUSED: awaiting user approval for " + s.id + " (" + s.action + " -> " + resolvedTarget + ")");
                return new RunResult(RunResult.Status.PENDING_APPROVAL, dryRun,
                        "Approval required at step " + s.id, trace, s.id, s.action.name(), resolvedTarget, i, vars);
            }
            if (dryRun) {
                trace.add("DRY_RUN: " + s.id + " " + s.action + " -> " + resolvedTarget
                        + (needsApproval ? " [would require approval]" : ""));
                continue;
            }

            boolean sideEffect = isSideEffecting(s.action);
            Exception lastErr = null;
            boolean done = false;
            for (int attempt = 0; attempt <= s.maxRetries; attempt++) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    trace.add("CANCELLED: during step " + s.id);
                    return new RunResult(RunResult.Status.CANCELLED, false, "Workflow cancelled.", trace, "", "", "", i, vars);
                }
                if (!emitPhaseStrict(phaseListener, ApprovalRecovery.PHASE_EXECUTING, s.id,
                    "Executing step " + s.id + " (" + s.action.name() + ")")) {
                    if (i == startIndex) {
                        String msg = "Stopped before executing step " + s.id
                            + " because durable phase persistence failed; no action ran.";
                        trace.add("FAILED: " + s.id + " -> phase persistence failed (no action ran)");
                        return new RunResult(RunResult.Status.FAILED, false, msg, trace, s.id, s.action.name(), resolvedTarget, i, vars);
                    } else {
                        String msg = "Outcome unknown; review required. Prior step(s) completed, but durable phase persistence failed before step "
                            + s.id + " (" + s.action.name() + " did not run) — do not auto-retry.";
                        trace.add("OUTCOME_UNKNOWN: " + s.id + " -> phase persistence failed before step");
                        return new RunResult(RunResult.Status.OUTCOME_UNKNOWN, false, msg, trace, s.id, s.action.name(), resolvedTarget, i, vars);
                    }
                }
                try {
                    String out = executor.execute(
                        new Step(s.id, s.action, resolvedTarget, s.requiresApproval, s.maxRetries, s.condition, s.conditionValue),
                        vars);
                    vars.put("last_output", out == null ? "" : out);
                    vars.put("step." + s.id, out == null ? "" : out);
                    trace.add("OK: " + s.id + " " + s.action + " (attempt " + (attempt + 1) + ")");
                    if (!emitPhaseStrict(phaseListener, ApprovalRecovery.PHASE_STEP_COMPLETED, s.id,
                        "Step " + s.id + " (" + s.action.name() + ") completed")) {
                        String msg = "Outcome unknown; review required. Step " + s.id + " (" + s.action.name()
                            + ") ran, but durable completion phase could not be recorded — do not auto-retry.";
                        trace.add("OUTCOME_UNKNOWN: " + s.id + " -> completion phase persistence failed");
                        return new RunResult(RunResult.Status.OUTCOME_UNKNOWN, false, msg, trace, s.id, s.action.name(), resolvedTarget, i, vars);
                    }
                    done = true;
                    break;
                } catch (UnsupportedOperationException unsupported) {
                    trace.add("UNSUPPORTED: " + s.id + " " + s.action + " (" + safeMsg(unsupported) + ")");
                    return new RunResult(RunResult.Status.UNSUPPORTED, false,
                            "Action " + s.action + " is not supported at step " + s.id, trace, "", "", "", i, vars);
                } catch (IllegalArgumentException | SecurityException deterministicReject) {
                    // Explicit pre-action policy/validation rejection — no side effect occurred
                    String msg = safeMsg(deterministicReject);
                    trace.add("FAILED: " + s.id + " -> " + msg);
                    return new RunResult(RunResult.Status.FAILED, false, "Step " + s.id + " rejected: " + msg, trace, "", "", "", i, vars);
                } catch (Exception e) {
                    if (sideEffect) {
                        // Never auto-retry a side-effecting step after an ambiguous failure
                        String msg = safeMsg(e);
                        trace.add("OUTCOME_UNKNOWN: " + s.id + " " + s.action + " -> " + msg);
                        return new RunResult(
                            RunResult.Status.OUTCOME_UNKNOWN,
                            false,
                            "Outcome unknown; review required at step " + s.id + " (" + s.action.name() + "): " + msg + " — not retried.",
                            trace, s.id, s.action.name(), resolvedTarget, i, vars);
                    }
                    lastErr = e;
                    trace.add("RETRY: " + s.id + " attempt " + (attempt + 1) + " -> " + safeMsg(e));
                }
            }
            if (!done) {
                String msg = lastErr == null ? "unknown error" : safeMsg(lastErr);
                trace.add("FAILED: " + s.id + " -> " + msg);
                return new RunResult(RunResult.Status.FAILED, false, "Step " + s.id + " failed: " + msg, trace, "", "", "", i, vars);
            }
        }
        if (!dryRun && !emitPhaseStrict(phaseListener, ApprovalRecovery.PHASE_ALL_STEPS_COMPLETED, "",
            "All workflow steps completed")) {
            String msg = "Outcome unknown; review required. Steps ran, but final completion phase could not be recorded — do not auto-retry.";
            trace.add("OUTCOME_UNKNOWN: all_steps_completed phase persistence failed");
            return new RunResult(RunResult.Status.OUTCOME_UNKNOWN, false, msg, trace, "", "", "", wf.steps.size(), vars);
        }
        return new RunResult(dryRun ? RunResult.Status.SIMULATED : RunResult.Status.EXECUTED,
                dryRun, dryRun ? "Simulation validated. No actions ran." : "Workflow completed", trace, "", "", "", wf.steps.size(), vars);
    }

    private static boolean emitPhaseStrict(ExecutionPhaseListener listener, String phase, String stepId, String detail) {
        if (listener == null) return true;
        try {
            return listener.onPhase(phase, stepId, detail);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean matchesCondition(Step s, String prev) {
        if (s.condition == Condition.IF_PREV_NON_EMPTY) return prev != null && !prev.trim().isEmpty();
        if (s.condition == Condition.IF_PREV_CONTAINS) {
            return prev != null && prev.toLowerCase(Locale.ROOT).contains(s.conditionValue.toLowerCase(Locale.ROOT));
        }
        return true;
    }

    private static String safeMsg(Throwable t) {
        return (t == null || t.getMessage() == null || t.getMessage().isEmpty())
            ? (t == null ? "error" : t.getClass().getSimpleName())
            : t.getMessage();
    }

    public static String interpolate(String template, Map<String, String> vars) {
        if (template == null || vars == null || vars.isEmpty()) return template == null ? "" : template;
        String out = template;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("{{" + e.getKey() + "}}", e.getValue() == null ? "" : e.getValue());
        }
        return out;
    }

    public static Workflow findTemplateById(String id) {
        for (Workflow wf : builtInTemplates()) {
            if (wf.id.equals(id)) return wf;
        }
        return null;
    }

    public static List<Workflow> builtInTemplates() {
        return Arrays.asList(
                new Workflow("tpl.daily_briefing", "Daily Topic Briefing", TriggerType.SCHEDULE, 1440,
                        Arrays.asList(
                                new Step("s1", ActionType.OPEN_PAGE, "{{url}}", false, 1),
                                new Step("s2", ActionType.EXTRACT_INFO, "main", false, 0, Condition.IF_PREV_NON_EMPTY, ""),
                                new Step("s3", ActionType.RUN_AI, "Summarize key updates with citations", false, 1, Condition.IF_PREV_NON_EMPTY, ""),
                                new Step("s4", ActionType.GENERATE_REPORT, "Daily Briefing", false, 0, Condition.IF_PREV_NON_EMPTY, ""),
                                new Step("s5", ActionType.NOTIFY, "Briefing ready in Agent Inbox", false, 0)
                        ),
                        Collections.singletonMap("url", "https://news.ycombinator.com"), 1),
                new Workflow("tpl.release_watch", "GitHub Release Watcher", TriggerType.WEBSITE_CHANGE, 360,
                        Arrays.asList(
                                new Step("s1", ActionType.OPEN_PAGE, "{{repo_releases_url}}", false, 1),
                                new Step("s2", ActionType.EXTRACT_INFO, "release", false, 0, Condition.IF_PREV_NON_EMPTY, ""),
                                new Step("s3", ActionType.NOTIFY, "Release check finished", false, 0)
                        ),
                        Collections.singletonMap("repo_releases_url", "https://github.com"), 1),
                new Workflow("tpl.download_note", "Post-Download Research Note", TriggerType.DOWNLOAD_COMPLETE, 60,
                        Arrays.asList(
                                new Step("s1", ActionType.CREATE_NOTE, "Saved {{file_name}}", false, 0),
                                new Step("s2", ActionType.REQUEST_APPROVAL, "Log approved follow-up note for {{file_name}}?", true, 0),
                                new Step("s3", ActionType.NOTIFY, "Approved note follow-up completed for {{file_name}}", false, 0)
                        ),
                        Collections.singletonMap("file_name", "report.pdf"), 1)
        );
    }
}
