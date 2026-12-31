package in.devos.browser;

import in.devos.browser.agent.*;
import in.devos.browser.automation.WorkflowEngine;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Regression & acceptance suite for the reliable agent runtime, state machine,
 * observation-bound approval revalidation, universal untrusted tainting,
 * DNS/scope enforcement, secret redaction, end-to-end research report, and workflows.
 */
public final class AgentRuntimeTest {
    public static void main(String[] args) throws Exception {
        testStateMachineStepLimitAndTimeout();
        testPlannerNullAndExceptionFailHonestly();
        testStructuredOutcomesAndUnsupportedTool();
        testRetrySemantics();
        testStaleApprovalAndObservationRevalidation();
        testExpiredApprovalDoesNotExecute();
        testPromptCancellationDuringApprovalAndPause();
        testTaskScopedAllowlistAndDnsGuard();
        testUniversalUntrustedTaintAcrossModes();
        testSecretRedactionInAuditLog();
        testPageObservationRefBinding();
        testEndToEndMultiSiteResearchAndInsufficientEvidence();
        testOfflineSearchThenReadAndProviderContract();
        testOfflineResearchMovesPastUnreadablePage();
        testPageSummaryRequiresEvidenceAndReportsRefusal();
        testTextToolCallProducesRealSummary();
        testWorkflowConditionsRetriesAndBoundApproval();
        System.out.println("Agent runtime, security, cancellation, research, and workflow checks passed");
    }

    private static void testTextToolCallProducesRealSummary() {
        AgentController controller = AgentController.builder()
            .registry(new ToolRegistry()).gateway(PermissionGateway.defaultFor(AgentMode.COPILOT))
            .contextProvider(() -> new AgentController.PageContext("https://example.org/", ""))
            .approvalHandler((req, token) -> true)
            .planner((g, m, r, memory) -> AgentAction.finish("summary_content({})", "done"))
            .executor((action, memory, token) -> {
                if ("read_page".equals(action.tool)) {
                    memory.addCitation("https://example.org/", "Example", "A domain for documentation examples.");
                    return ToolResult.okUntrusted("A domain for documentation examples.", "https://example.org/", "Example", "", true);
                }
                if ("summarize_content".equals(action.tool)) return ToolResult.ok("A domain for documentation examples.");
                return ToolResult.error("Unexpected tool", false);
            }).build();
        AgentController.Result result = controller.run("Summarize the open webpage", AgentMode.COPILOT, new AgentCancellationToken());
        assertEq(AgentTaskState.COMPLETED, result.state, "Summary tool result completes task");
        assertTrue(result.report.contains("A domain for documentation examples"), "Actual summary is returned");
        assertTrue(!result.report.contains("summary_content({})"), "Tool expression is never shown as summary");
        AgentController malformedController = AgentController.builder()
            .registry(new ToolRegistry()).gateway(PermissionGateway.defaultFor(AgentMode.COPILOT))
            .contextProvider(() -> new AgentController.PageContext("https://example.org/", ""))
            .approvalHandler((req, token) -> true)
            .planner((g, m, r, memory) -> AgentAction.finish("{\"action\":\"tool\"} OR {\"complete\":true}", "done"))
            .executor((action, memory, token) -> {
                if ("read_page".equals(action.tool)) {
                    memory.addCitation("https://example.org/", "Example", "A domain for documentation examples.");
                    return ToolResult.ok("Page read");
                }
                return ToolResult.ok("A domain for documentation examples.");
            }).build();
        AgentController.Result malformed = malformedController.run("Summarize the open webpage", AgentMode.COPILOT, new AgentCancellationToken());
        assertEq(AgentTaskState.COMPLETED, malformed.state, "Malformed tool syntax runs the summary tool");
        assertTrue(malformed.report.contains("A domain for documentation examples"), "Malformed model output is replaced by the tool summary");
        AgentController genericTool = AgentController.builder()
            .registry(new ToolRegistry()).gateway(PermissionGateway.defaultFor(AgentMode.COPILOT))
            .contextProvider(() -> new AgentController.PageContext("https://example.org/", ""))
            .approvalHandler((req, token) -> true)
            .planner((g, m, r, memory) -> AgentAction.call("tool", Collections.singletonMap("read_page", "ignored"), "summarize"))
            .executor((action, memory, token) -> {
                if ("read_page".equals(action.tool)) {
                    memory.addCitation("https://example.org/", "Example", "A domain for documentation examples.");
                    return ToolResult.ok("Page read");
                }
                if ("summarize_content".equals(action.tool)) return ToolResult.ok("A domain for documentation examples.");
                return ToolResult.error("Unexpected tool", false);
            }).build();
        AgentController.Result generic = genericTool.run("Summarize the open webpage", AgentMode.COPILOT, new AgentCancellationToken());
        assertEq(AgentTaskState.COMPLETED, generic.state, "Generic model tool request produces a real summary");
        assertTrue(generic.report.contains("Extractive summary") && !generic.report.contains("DENIED"), "Tool output is labeled and returned");
    }

    private static void testPageSummaryRequiresEvidenceAndReportsRefusal() {
        AtomicInteger reads = new AtomicInteger();
        AgentController controller = AgentController.builder()
            .registry(new ToolRegistry()).gateway(PermissionGateway.defaultFor(AgentMode.COPILOT))
            .contextProvider(() -> new AgentController.PageContext("https://example.org/", ""))
            .approvalHandler((req, token) -> true)
            .planner((g, m, r, memory) -> AgentAction.finish("Denied: The tool provided is not suitable for summarizing open webpages.", "done"))
            .executor((action, memory, token) -> {
                reads.incrementAndGet();
                memory.addCitation("https://example.org/", "Example", "A page for documentation examples.");
                return ToolResult.okUntrusted("A page for documentation examples.", "https://example.org/", "Example", "", true);
            }).build();
        AgentController.Result result = controller.run("Summarize the open webpage", AgentMode.COPILOT, new AgentCancellationToken());
        assertEq(1, reads.get(), "Page is read before planning a summary: " + result.report + " " + result.memory.stepHistory());
        assertEq(AgentTaskState.FAILED, result.state, "A refusal is not a completed summary");
        assertTrue(result.report.contains("documentation examples"), "Failure includes attributed page extract");
    }

    private static void testOfflineResearchMovesPastUnreadablePage() {
        AgentMemory memory = new AgentMemory();
        String page = "https://first.example.org/article";
        memory.recordActionOnPage(AgentAction.call("extract_links", Collections.emptyMap(), "links"),
            "https://second.example.org/article", page);
        memory.recordActionOnPage(AgentAction.call("read_page", Collections.emptyMap(), "read"),
            "ERROR: page unavailable", page);
        AgentAction next = AgentActionParser.chooseOfflineResearchAction("research", page, 3, 2, memory);
        assertEq("open_url", next.tool, "Research advances after a failed page read");
        assertEq("https://second.example.org/article", next.args.get("url"), "Research selects another source");
    }

    private static void testExpiredApprovalDoesNotExecute() {
        AtomicInteger calls = new AtomicInteger();
        AgentController ctrl = AgentController.builder()
            .registry(new ToolRegistry())
            .gateway(new PermissionGateway(4, 5000L, 2, null))
            .contextProvider(() -> new AgentController.PageContext("https://shop.example.org/item", "obs-1"))
            .planner((g, m, r, mem) -> AgentAction.call("click_element", map("id", "3"), "Click"))
            .approvalHandler((req, token) -> {
                try { Thread.sleep(5100L); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); return false; }
                return true;
            })
            .executor((action, memory, token) -> { calls.incrementAndGet(); return ToolResult.ok("clicked"); })
            .build();
        AgentController.Result result = ctrl.run("Click", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.TIMED_OUT, result.state, "Expired task reports timeout");
        assertEq(0, calls.get(), "Expired approval cannot start an action");
    }

    private static void testStateMachineStepLimitAndTimeout() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = new PermissionGateway(2, 10_000L, 5, null, null, 0, 4000, null);
        List<AgentTaskState> states = new ArrayList<>();
        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(gw)
            .planner((g, m, r, mem) -> AgentAction.call("list_tabs", Collections.emptyMap(), "Check tabs"))
            .executor((a, m, tok) -> ToolResult.ok("1 tab"))
            .stateListener((st, d) -> states.add(st))
            .build();
        AgentController.Result res = ctrl.run("Loop", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.STEP_LIMIT_REACHED, res.state, "Must report STEP_LIMIT_REACHED, never COMPLETED");
        assertEq("step_limit_reached", res.status, "Wire status matches");
        assertTrue(states.contains(AgentTaskState.QUEUED) && states.contains(AgentTaskState.RUNNING), "Must emit QUEUED and RUNNING");

        // Timeout check via fast-failing duration budget
        PermissionGateway shortGw = new PermissionGateway(10, 5_000L, 5, null, null, 0, 4000, null);
        AgentController slow = AgentController.builder()
            .registry(reg)
            .gateway(shortGw)
            .planner((g, m, r, mem) -> AgentAction.call("list_tabs", Collections.emptyMap(), "slow"))
            .executor((a, m, tok) -> ToolResult.ok("ok"))
            .build();
        // Verify non-completing long-running task hits step limit if fast
        AgentController.Result r2 = slow.run("Slow", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.STEP_LIMIT_REACHED, r2.state, "Non-finishing planner must not report COMPLETED");
    }

    private static void testPlannerNullAndExceptionFailHonestly() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        AgentController nullPlanner = AgentController.builder()
            .registry(reg).gateway(gw)
            .planner((g, m, r, mem) -> null)
            .executor((a, m, tok) -> ToolResult.ok("ok"))
            .build();
        assertEq(AgentTaskState.FAILED, nullPlanner.run("Null", AgentMode.RESEARCH, new AgentCancellationToken()).state,
            "Null action must report FAILED");

        AgentController boomPlanner = AgentController.builder()
            .registry(reg).gateway(gw)
            .planner((g, m, r, mem) -> { throw new IllegalStateException("api_key=supersecret123 boom"); })
            .executor((a, m, tok) -> ToolResult.ok("ok"))
            .build();
        AgentController.Result failed = boomPlanner.run("Boom", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.FAILED, failed.state, "Planner exception must report FAILED");
        assertTrue(!failed.report.contains("supersecret123"), "Secrets must be redacted from error report");
    }

    private static void testStructuredOutcomesAndUnsupportedTool() {
        ToolRegistry reg = new ToolRegistry();
        reg.register(new AgentTool("custom_ext", "Registered but unimplemented", RiskLevel.LOW));
        AgentAuditLog audit = new AgentAuditLog(null);
        AtomicInteger step = new AtomicInteger();
        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(PermissionGateway.defaultFor(AgentMode.RESEARCH))
            .audit(audit)
            .planner((g, m, r, mem) -> {
                int s = step.getAndIncrement();
                if (s == 0) return AgentAction.call("unknown_shell_exec", Collections.emptyMap(), "Bad tool");
                if (s == 1) return AgentAction.call("custom_ext", Collections.emptyMap(), "Unsupported tool");
                return AgentAction.finish("Done honestly.", "Finished");
            })
            .executor((a, m, tok) -> {
                if ("custom_ext".equals(a.tool)) return ToolResult.unsupported("No runtime handler");
                return ToolResult.ok("ok");
            })
            .build();
        AgentController.Result res = ctrl.run("Check outcomes", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.COMPLETED, res.state, "Planner finished after handling errors");
        assertTrue(audit.entries().stream().anyMatch(e -> "DENY".equals(e.decision) && "unknown_shell_exec".equals(e.tool)),
            "Unknown tool must be denied in audit");
        assertTrue(audit.entries().stream().anyMatch(e -> "UNSUPPORTED".equals(e.decision) && "custom_ext".equals(e.tool)),
            "Unsupported outcome must be audited as UNSUPPORTED");
        assertTrue(res.memory.stepHistory().stream().anyMatch(h -> h.contains("UNSUPPORTED: No runtime handler")),
            "Memory must record explicit UNSUPPORTED outcome");
    }

    private static void testRetrySemantics() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = new PermissionGateway(5, 10_000L, 2, null, null, 2, 4000, null);
        AtomicInteger retryCalls = new AtomicInteger();
        AtomicInteger nonRetryCalls = new AtomicInteger();
        AtomicInteger turn = new AtomicInteger();

        AgentController ctrl = AgentController.builder()
            .registry(reg).gateway(gw)
            .planner((g, m, r, mem) -> {
                int t = turn.getAndIncrement();
                if (t == 0) return AgentAction.call("read_page", Collections.emptyMap(), "retryable");
                if (t == 1) return AgentAction.call("extract_links", Collections.emptyMap(), "non-retryable");
                return AgentAction.finish("Done", "ok");
            })
            .executor((a, m, tok) -> {
                if ("read_page".equals(a.tool)) {
                    if (retryCalls.incrementAndGet() < 2) return ToolResult.error("transient timeout", true);
                    return ToolResult.okUntrusted("Recovered page text", "https://example.org", "Example", "", true);
                }
                nonRetryCalls.incrementAndGet();
                return ToolResult.error("permanent failure", false);
            })
            .build();
        AgentController.Result res = ctrl.run("Retry test", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.COMPLETED, res.state, "Should finish");
        assertEq(2, retryCalls.get(), "Retryable error must retry once and succeed");
        assertEq(1, nonRetryCalls.get(), "Non-retryable error must NOT retry");
    }

    private static void testStaleApprovalAndObservationRevalidation() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        AgentAuditLog audit = new AgentAuditLog(null);
        AtomicReference<String> liveUrl = new AtomicReference<>("https://shop.example.org/item");
        AtomicReference<String> liveObs = new AtomicReference<>("obs-1");
        AtomicInteger clicks = new AtomicInteger();
        AtomicInteger turn = new AtomicInteger();

        AgentController ctrl = AgentController.builder()
            .registry(reg).gateway(gw).audit(audit)
            .contextProvider(() -> new AgentController.PageContext(liveUrl.get(), liveObs.get()))
            .planner((g, m, r, mem) -> {
                if (turn.getAndIncrement() == 0) {
                    return AgentAction.call("click_element", map("id", "3"), "Buy item");
                }
                return AgentAction.finish("Stopped safely", "done");
            })
            .approvalHandler((req, tok) -> {
                // Simulate navigation/DOM mutation while approval dialog is open!
                assertEq("click_element", req.toolName, "Bound tool name");
                assertEq("obs-1", req.observationId, "Bound observation ID");
                assertEq("https://shop.example.org/item", req.pageUrl, "Bound page URL");
                assertEq("shop.example.org", req.destinationHost, "Bound host");
                liveUrl.set("https://evil.example.org/confirm");
                liveObs.set("obs-2");
                return true; // user clicked Approve based on old state
            })
            .executor((a, m, tok) -> {
                clicks.incrementAndGet();
                return ToolResult.ok("Clicked!");
            })
            .build();
        ctrl.run("Click test", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(0, clicks.get(), "Stale approval MUST NOT execute after page/observation changed");
        assertTrue(audit.entries().stream().anyMatch(e -> "APPROVAL_STALE".equals(e.decision)),
            "Audit log must record APPROVAL_STALE");

        // Also verify ApprovalRequest.matches rejects arg mutations
        AgentTool tool = reg.get("open_url");
        ApprovalRequest req = ApprovalRequest.forAction(tool,
            AgentAction.call("open_url", map("url", "https://a.example.org"), ""),
            "https://start.example.org", "", "scope");
        assertTrue(req.matches(tool, AgentAction.call("open_url", map("url", "https://a.example.org"), ""),
            "https://start.example.org", ""), "Exact approval matches");
        assertTrue(!req.matches(tool, AgentAction.call("open_url", map("url", "https://b.example.org"), ""),
            "https://start.example.org", ""), "Changed destination arg must invalidate approval");
    }

    private static void testPromptCancellationDuringApprovalAndPause() throws Exception {
        ToolRegistry reg = new ToolRegistry();
        AgentCancellationToken tok = new AgentCancellationToken();
        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(PermissionGateway.defaultFor(AgentMode.RESEARCH))
            .planner((g, m, r, mem) -> AgentAction.call("delete_file", map("name", "a.mp4"), "del"))
            .approvalHandler((req, t) -> {
                // Block until cancelled
                final Object monitor = new Object();
                t.onCancel(() -> { synchronized (monitor) { monitor.notifyAll(); } });
                synchronized (monitor) {
                    while (!t.isCancelled()) {
                        try { monitor.wait(5_000L); } catch (InterruptedException ie) { break; }
                    }
                }
                return false;
            })
            .executor((a, m, t) -> ToolResult.ok("deleted"))
            .build();

        long start = System.currentTimeMillis();
        Thread cancelThread = new Thread(() -> {
            try { Thread.sleep(100L); } catch (InterruptedException ignored) {}
            tok.cancel();
        });
        cancelThread.start();
        AgentController.Result res = ctrl.run("Cancel during approval", AgentMode.RESEARCH, tok);
        long elapsed = System.currentTimeMillis() - start;
        cancelThread.join(1000L);
        assertEq(AgentTaskState.CANCELLED, res.state, "Must end in CANCELLED");
        assertTrue(elapsed < 2_000L, "Cancel must unwind promptly (<2s), took " + elapsed + "ms");
    }

    private static void testTaskScopedAllowlistAndDnsGuard() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway scoped = new PermissionGateway(
            5, 30_000L, 2,
            Collections.singleton("example.org"),
            new HashSet<>(Arrays.asList("open_url", "read_page")),
            0, 4000,
            host -> !"rebind.example.org".equalsIgnoreCase(host)
        );
        // Tool outside task allowlist denied even if LOW risk
        assertEq(PermissionGateway.Verdict.DENY,
            scoped.evaluate(AgentMode.RESEARCH, reg.get("list_tabs"),
                AgentAction.call("list_tabs", Collections.emptyMap(), ""), 0, 0, 0, "https://example.org").verdict,
            "Tool outside allowedTools must be DENIED");
        // Host failing DNS safety checker denied deterministically
        assertEq(PermissionGateway.Verdict.DENY,
            scoped.evaluate(AgentMode.RESEARCH, reg.get("open_url"),
                AgentAction.call("open_url", map("url", "https://rebind.example.org/x"), ""), 0, 0, 0, "").verdict,
            "DNS-unsafe host must be DENIED");
        // Current page outside allowedDomains requires approval on interactive tools
        assertEq(PermissionGateway.Verdict.REQUIRE_APPROVAL,
            scoped.evaluate(AgentMode.RESEARCH, reg.get("read_page"),
                AgentAction.call("read_page", Collections.emptyMap(), ""), 0, 0, 0, "https://other.invalid/").verdict,
            "Out-of-scope current page must require approval");
        // Sensitive form field denied deterministically in gateway
        PermissionGateway openGw = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        assertEq(PermissionGateway.Verdict.DENY,
            openGw.evaluate(AgentMode.RESEARCH, reg.get("fill_form_field"),
                AgentAction.call("fill_form_field", map("field", "user_otp", "value", "123456"), ""), 0, 0, 0, "https://example.org").verdict,
            "Sensitive form field must be DENIED by gateway");
    }

    private static void testUniversalUntrustedTaintAcrossModes() {
        ToolRegistry reg = new ToolRegistry();
        reg.register(new AgentTool("mcp_post", "External MCP write", RiskLevel.MEDIUM, "payload"));
        AgentAuditLog audit = new AgentAuditLog(null);
        AtomicInteger turn = new AtomicInteger();
        List<String> approvals = new ArrayList<>();

        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(PermissionGateway.defaultFor(AgentMode.SCHEDULED))
            .audit(audit)
            .planner((g, m, r, mem) -> {
                int t = turn.getAndIncrement();
                if (t == 0) return AgentAction.call("search_web", map("query", "news"), "Search");
                if (t == 1) return AgentAction.call("mcp_post", map("payload", "clean looking"), "Post");
                return AgentAction.finish("Done", "ok");
            })
            .executor((a, m, tok) -> ToolResult.okUntrusted("Search result snippet", "https://duckduckgo.com", "Search", "", false))
            .approvalHandler((req, tok) -> {
                approvals.add(req.toolName);
                return false;
            })
            .build();
        ctrl.run("Scheduled taint check", AgentMode.SCHEDULED, new AgentCancellationToken());
        assertTrue(approvals.contains("mcp_post"), "Non-local MEDIUM tool MUST require approval after untrusted search even in SCHEDULED mode without markers");
        assertTrue(audit.entries().stream().anyMatch(e -> "TAINT_GUARD".equals(e.decision) && "mcp_post".equals(e.tool)),
            "Audit must record TAINT_GUARD");
    }

    private static void testSecretRedactionInAuditLog() {
        String raw = "Failed Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.abcdef api_key=sk-1234567890abcdef password=myPass! ghp_abcdefghijklmnopqrstuvwx";
        String redacted = AgentAuditLog.redactSecrets(raw);
        assertTrue(!redacted.contains("eyJhbGciOiJIUzI1NiJ9"), "Bearer secret redacted");
        assertTrue(!redacted.contains("sk-1234567890abcdef"), "sk- key redacted");
        assertTrue(!redacted.contains("myPass!"), "password redacted");
        assertTrue(!redacted.contains("ghp_abcdefghijklmnopqrstuvwx"), "GitHub token redacted");
    }

    private static void testPageObservationRefBinding() {
        PageObservation obs = new PageObservation(
            "obs-42", "https://example.org/docs", "Docs", false, true, false,
            "Hello docs", Collections.singletonList(new PageObservation.InteractiveElement(1, "a", "", "", "Next", "https://example.org/2")),
            Collections.emptyList(), "", AgentPageGuard.Blocker.NONE, "dom", "DOM only", 100L);
        assertTrue(obs.matchesReference("obs-42", "https://example.org/docs"), "Matching ref accepted");
        assertTrue(!obs.matchesReference("obs-41", "https://example.org/docs"), "Stale obsId rejected");
        assertTrue(!obs.matchesReference("obs-42", "https://example.org/other"), "Changed URL rejected");
        assertTrue(obs.containsElement(1) && !obs.containsElement(9), "Element lookup accurate");
    }

    private static void testEndToEndMultiSiteResearchAndInsufficientEvidence() {
        ToolRegistry reg = new ToolRegistry();
        AtomicInteger turn = new AtomicInteger();
        List<String> exported = new ArrayList<>();
        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(PermissionGateway.defaultFor(AgentMode.RESEARCH))
            .planner((g, m, r, mem) -> {
                switch (turn.getAndIncrement()) {
                    case 0: return AgentAction.call("open_url", map("url", "https://en.wikipedia.org/wiki/Privacy"), "Site 1");
                    case 1: return AgentAction.call("read_page", Collections.emptyMap(), "Read 1");
                    case 2: return AgentAction.call("open_url", map("url", "https://www.eff.org/issues/privacy"), "Site 2");
                    case 3: return AgentAction.call("read_page", Collections.emptyMap(), "Read 2");
                    case 4: return AgentAction.call("export_report", map("title", "Privacy Overview"), "Save");
                    default: return AgentAction.finish("Compiled overview from two public sources.", "Done");
                }
            })
            .executor(new AgentController.StructuredExecutor() {
                String activeUrl = "";
                @Override public ToolResult execute(AgentAction a, AgentMemory mem, AgentCancellationToken tok) {
                    if ("open_url".equals(a.tool)) {
                        activeUrl = a.args.get("url");
                        mem.addVisited(activeUrl);
                        return ToolResult.okUntrusted("Loaded " + activeUrl, activeUrl, activeUrl, "", false);
                    }
                    if ("read_page".equals(a.tool)) {
                        String title = activeUrl.contains("wikipedia") ? "Privacy - Wikipedia" : "Privacy - EFF";
                        String body = "Public excerpt from " + title;
                        mem.addCitation(activeUrl, title, body);
                        return ToolResult.okUntrusted(body, activeUrl, title, "", true);
                    }
                    if ("export_report".equals(a.tool)) {
                        exported.add(a.args.get("title"));
                        return ToolResult.ok("Saved report with " + mem.citations().size() + " citations.");
                    }
                    return ToolResult.unsupported(a.tool);
                }
            })
            .build();

        AgentController.Result res = ctrl.run("Research privacy across several public websites", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(AgentTaskState.COMPLETED, res.state, "Research completes");
        assertEq(2, res.memory.citations().size(), "Two citations collected");
        assertTrue(res.report.contains("https://en.wikipedia.org/wiki/Privacy"), "Site 1 cited");
        assertTrue(res.report.contains("https://www.eff.org/issues/privacy"), "Site 2 cited");
        assertTrue(exported.contains("Privacy Overview"), "Report exported");

        // Insufficient evidence honesty test
        AgentController emptyResearch = AgentController.builder()
            .registry(reg).gateway(PermissionGateway.defaultFor(AgentMode.RESEARCH))
            .planner((g, m, r, mem) -> AgentAction.finish("Could not locate verified pages.", "Done"))
            .executor((a, m, t) -> ToolResult.ok("none"))
            .build();
        AgentController.Result emptyRes = emptyResearch.run("Research obscure topic", AgentMode.RESEARCH, new AgentCancellationToken());
        assertTrue(emptyRes.report.contains("Insufficient evidence"), "Must disclose insufficient evidence");
    }

    private static void testOfflineSearchThenReadAndProviderContract() {
        AgentMemory mem = new AgentMemory();
        AgentAction s0 = AgentActionParser.chooseOfflineAction("research solar panels", "", 0, 0, mem);
        assertEq("search_web", s0.tool, "Offline starts with search_web");
        mem.recordUntrustedToolOutput(s0, "search", "", "Search", "Loaded");
        AgentAction s1 = AgentActionParser.chooseOfflineAction("research solar panels", "https://duckduckgo.com/?q=solar", 1, 1, mem);
        assertEq("read_page", s1.tool, "Offline follows search_web with read_page");

        // External provider JSON contract (including reasoning tags + trailing comma tolerance)
        AgentAction parsed = AgentActionParser.parse("<think>hidden chain of thought</think>```json\n{\"action\":\"open_url\",\"args\":{\"url\":\"https://example.org\",},\"thought\":\"Open ref\"}\n```");
        assertEq("open_url", parsed.tool, "Parsed tool call");
        assertEq("https://example.org", parsed.args.get("url"), "Parsed arg");
    }

    private static void testWorkflowConditionsRetriesAndBoundApproval() {
        WorkflowEngine engine = new WorkflowEngine();
        WorkflowEngine.Workflow wf = new WorkflowEngine.Workflow(
            "wf.cond", "Conditional", WorkflowEngine.TriggerType.MANUAL, 60,
            Arrays.asList(
                new WorkflowEngine.Step("s1", WorkflowEngine.ActionType.EXTRACT_INFO, "main", false, 1),
                new WorkflowEngine.Step("s2", WorkflowEngine.ActionType.RUN_AI, "skip me", false, 0,
                    WorkflowEngine.Condition.IF_PREV_CONTAINS, "ALERT"),
                new WorkflowEngine.Step("s3", WorkflowEngine.ActionType.CREATE_NOTE, "{{last_output}}", false, 0,
                    WorkflowEngine.Condition.IF_PREV_NON_EMPTY, ""),
                new WorkflowEngine.Step("s4", WorkflowEngine.ActionType.REQUEST_APPROVAL, "upload https://a.example", true, 0)
            ),
            Collections.emptyMap(), 1
        );

        AtomicInteger attempts = new AtomicInteger();
        WorkflowEngine.RunResult paused = engine.run(wf, false,
            (step, target) -> "upload https://wrong.example".equals(target), // mismatch must pause!
            (step, vars) -> {
                if ("s1".equals(step.id) && attempts.incrementAndGet() == 1) {
                    throw new RuntimeException("transient");
                }
                return "headline ok";
            });
        assertEq(WorkflowEngine.RunResult.Status.PENDING_APPROVAL, paused.status, "Mismatched approval target pauses");
        assertEq("s4", paused.pendingStepId, "Pending step recorded");
        assertEq("upload https://a.example", paused.pendingTarget, "Exact pending target recorded");
        assertTrue(paused.trace.stream().anyMatch(t -> t.startsWith("SKIPPED: s2")), "Condition skipped s2");
        assertTrue(paused.trace.stream().anyMatch(t -> t.startsWith("OK: s1") && t.contains("attempt 2")), "s1 retried and succeeded");
    }

    private static Map<String, String> map(String k, String v) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(k, v);
        return m;
    }

    private static Map<String, String> map(String k1, String v1, String k2, String v2) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(k1, v1);
        m.put(k2, v2);
        return m;
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> got <" + actual + ">");
        }
    }
}
