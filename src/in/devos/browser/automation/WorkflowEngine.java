package in.devos.browser.automation;

import java.util.*;

/**
 * Declarative automation workflow engine with bounded loops, approval gates,
 * dry-run support, variable interpolation, and strict rejection of executable scripts.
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

    public static final int MAX_STEPS = 25;
    public static final int MAX_LOOP_ITERATIONS = 10;

    public static final class Step {
        public final String id;
        public final ActionType action;
        public final String target;
        public final boolean requiresApproval;
        public final int maxRetries;

        public Step(String id, ActionType action, String target, boolean requiresApproval, int maxRetries) {
            this.id = id;
            this.action = action;
            this.target = target == null ? "" : target;
            this.requiresApproval = requiresApproval;
            this.maxRetries = Math.max(0, Math.min(maxRetries, 3));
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

    public interface StepExecutor {
        String execute(Step step, Map<String, String> vars) throws Exception;
    }

    public static final class RunResult {
        public enum Status {
            EXECUTED, SIMULATED, FAILED, UNSUPPORTED, PENDING_APPROVAL
        }

        public final Status status;
        public final boolean ok;
        public final boolean dryRun;
        public final boolean pausedForApproval;
        public final String message;
        public final List<String> trace;

        private RunResult(Status status, boolean dryRun, String message, List<String> trace) {
            this.status = status;
            this.ok = status == Status.EXECUTED || status == Status.SIMULATED;
            this.dryRun = dryRun;
            this.pausedForApproval = status == Status.PENDING_APPROVAL;
            this.message = message;
            this.trace = Collections.unmodifiableList(new ArrayList<>(trace));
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
        String err = validate(wf);
        if (err != null) {
            return new RunResult(RunResult.Status.FAILED, dryRun, err, Collections.emptyList());
        }
        if (!dryRun && executor == null) {
            List<String> unsupported = new ArrayList<>();
            for (Step step : wf.steps) {
                unsupported.add("UNSUPPORTED: " + step.id + " " + step.action);
            }
            return new RunResult(RunResult.Status.UNSUPPORTED, false,
                    "Live workflow execution is unavailable. No actions ran.", unsupported);
        }

        Map<String, String> vars = new LinkedHashMap<>(wf.variables);
        List<String> trace = new ArrayList<>();
        for (int i = 0; i < wf.steps.size(); i++) {
            Step s = wf.steps.get(i);
            String resolvedTarget = interpolate(s.target, vars);
            if ((s.requiresApproval || s.action == ActionType.REQUEST_APPROVAL) && !approvalGranted) {
                trace.add("PAUSED: awaiting user approval for " + s.id + " (" + s.action + " -> " + resolvedTarget + ")");
                return new RunResult(RunResult.Status.PENDING_APPROVAL, dryRun,
                        "Approval required at step " + s.id, trace);
            }
            if (dryRun) {
                boolean approval = s.requiresApproval || s.action == ActionType.REQUEST_APPROVAL;
                trace.add("DRY_RUN: " + s.id + " " + s.action + " -> " + resolvedTarget
                        + (approval ? " [would require approval]" : ""));
                continue;
            }
            Exception lastErr = null;
            boolean done = false;
            for (int attempt = 0; attempt <= s.maxRetries; attempt++) {
                try {
                    String out = executor.execute(new Step(s.id, s.action, resolvedTarget, s.requiresApproval, s.maxRetries), vars);
                    vars.put("last_output", out == null ? "" : out);
                    vars.put("step." + s.id, out == null ? "" : out);
                    trace.add("OK: " + s.id + " " + s.action + " (attempt " + (attempt + 1) + ")");
                    done = true;
                    break;
                } catch (UnsupportedOperationException unsupported) {
                    trace.add("UNSUPPORTED: " + s.id + " " + s.action);
                    return new RunResult(RunResult.Status.UNSUPPORTED, false,
                            "Action " + s.action + " is not supported at step " + s.id, trace);
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            if (!done) {
                String msg = lastErr == null ? "unknown error" : lastErr.getMessage();
                trace.add("FAILED: " + s.id + " -> " + msg);
                return new RunResult(RunResult.Status.FAILED, false, "Step " + s.id + " failed: " + msg, trace);
            }
        }
        return new RunResult(dryRun ? RunResult.Status.SIMULATED : RunResult.Status.EXECUTED,
                dryRun, dryRun ? "Simulation validated. No actions ran." : "Workflow completed", trace);
    }

    public static String interpolate(String template, Map<String, String> vars) {
        if (template == null || vars == null || vars.isEmpty()) return template == null ? "" : template;
        String out = template;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            out = out.replace("{{" + e.getKey() + "}}", e.getValue() == null ? "" : e.getValue());
        }
        return out;
    }

    public static List<Workflow> builtInTemplates() {
        return Arrays.asList(
                new Workflow("tpl.daily_briefing", "Daily Topic Briefing", TriggerType.SCHEDULE, 1440,
                        Arrays.asList(
                                new Step("s1", ActionType.OPEN_PAGE, "{{url}}", false, 1),
                                new Step("s2", ActionType.EXTRACT_INFO, "main", false, 0),
                                new Step("s3", ActionType.RUN_AI, "Summarize key updates with citations", false, 1),
                                new Step("s4", ActionType.GENERATE_REPORT, "Daily Briefing", false, 0),
                                new Step("s5", ActionType.NOTIFY, "Briefing ready in Agent Inbox", false, 0)
                        ),
                        Collections.singletonMap("url", "https://news.ycombinator.com"), 1),
                new Workflow("tpl.release_watch", "GitHub Release Watcher", TriggerType.WEBSITE_CHANGE, 360,
                        Arrays.asList(
                                new Step("s1", ActionType.OPEN_PAGE, "{{repo_releases_url}}", false, 1),
                                new Step("s2", ActionType.EXTRACT_INFO, "release", false, 0),
                                new Step("s3", ActionType.NOTIFY, "New release detected", false, 0)
                        ),
                        Collections.singletonMap("repo_releases_url", "https://github.com"), 1),
                new Workflow("tpl.download_note", "Post-Download Research Note", TriggerType.DOWNLOAD_COMPLETE, 60,
                        Arrays.asList(
                                new Step("s1", ActionType.CREATE_NOTE, "Saved {{file_name}}", false, 0),
                                new Step("s2", ActionType.REQUEST_APPROVAL, "Upload summary to remote MCP?", true, 0)
                        ),
                        Collections.singletonMap("file_name", "report.pdf"), 1)
        );
    }
}
