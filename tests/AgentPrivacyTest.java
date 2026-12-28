package in.devos.browser;

import in.devos.browser.agent.*;
import in.devos.browser.ai.DevOsServerGuard;
import in.devos.browser.ai.ResourceManager;
import in.devos.browser.ai.SmartModelRouter;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

public final class AgentPrivacyTest {
    public static void main(String[] args) {
        testTrackingParams();
        testSsrfGuard();
        testSearchTemplate();
        testPermissionGateway();
        testEndToEndResearchAgent();
        testApprovalDeniedAndCancel();
        testSmartModelRouter();
        testSkillRegistry();
        testResourceManagerAndStudio();
        testServerGuard();
        testAgentActionParserAndGuards();
        System.out.println("Privacy, Router, Skills, Studio, Resource, ServerGuard, and Agent checks passed");
    }

    static void testTrackingParams() {
        String cleaned = PrivacyEngine.stripTrackingParams(
            "https://example.com/article?id=42&utm_source=news&utm_medium=email&fbclid=abc123&gclid=xyz#section");
        assertEquals("https://example.com/article?id=42#section", cleaned);

        String untouched = PrivacyEngine.stripTrackingParams("https://example.com/search?q=android");
        assertEquals("https://example.com/search?q=android", untouched);

        String allRemoved = PrivacyEngine.stripTrackingParams("https://example.com/?utm_campaign=launch&msclkid=99");
        assertEquals("https://example.com/", allRemoved);
    }

    static void testSsrfGuard() {
        assertTrue(PrivacyEngine.isPublicHttpsUrl("https://en.wikipedia.org/wiki/Android"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("http://en.wikipedia.org/wiki/Android"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://localhost/admin"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://127.0.0.1:8080/v1"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://10.0.0.5/secret"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://192.168.1.1/"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://172.16.0.1/"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://169.254.169.254/latest/meta-data/"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://[::1]/"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://user:pass@example.com/"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("javascript:alert(1)"));
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("file:///etc/passwd"));
    }

    static void testSearchTemplate() {
        assertTrue(PrivacyEngine.isValidSearchTemplate("https://duckduckgo.com/?q={query}"));
        assertTrue(!PrivacyEngine.isValidSearchTemplate("http://duckduckgo.com/?q={query}"));
        assertTrue(!PrivacyEngine.isValidSearchTemplate("https://duckduckgo.com/?q=static"));
        assertTrue(!PrivacyEngine.isValidSearchTemplate("https://127.0.0.1/?q={query}"));
    }

    static void testPermissionGateway() {
        ToolRegistry reg = new ToolRegistry();
        AgentTool read = reg.get("read_page");
        AgentTool open = reg.get("open_url");
        AgentTool dl = reg.get("request_download");
        AgentTool del = reg.get("delete_file");

        PermissionGateway research = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        assertEquals(PermissionGateway.Verdict.DENY,
            research.evaluate(AgentMode.ASSISTANT, read, AgentAction.call("read_page", null, ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.ALLOW,
            research.evaluate(AgentMode.RESEARCH, read, AgentAction.call("read_page", null, ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.REQUIRE_APPROVAL,
            research.evaluate(AgentMode.COPILOT, read, AgentAction.call("read_page", null, ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.REQUIRE_APPROVAL,
            research.evaluate(AgentMode.RESEARCH, dl, AgentAction.call("request_download", map("url", "https://example.com/v.mp4"), ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.REQUIRE_APPROVAL,
            research.evaluate(AgentMode.RESEARCH, del, AgentAction.call("delete_file", map("name", "a.mp4"), ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.DENY,
            research.evaluate(AgentMode.RESEARCH, open, AgentAction.call("open_url", map("url", "https://127.0.0.1/secret"), ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.DENY,
            research.evaluate(AgentMode.RESEARCH, read, AgentAction.call("read_page", null, ""), 0, 0, 2).verdict);
        assertEquals(PermissionGateway.Verdict.DENY,
            research.evaluate(AgentMode.RESEARCH, read, AgentAction.call("read_page", null, ""), 12, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.DENY,
            research.evaluate(AgentMode.RESEARCH, null, AgentAction.call("eval_js", null, ""), 0, 0, 0).verdict);

        // Domain allowlist test
        PermissionGateway scoped = new PermissionGateway(5, 30_000, 2, Collections.singleton("wikipedia.org"));
        assertEquals(PermissionGateway.Verdict.ALLOW,
            scoped.evaluate(AgentMode.RESEARCH, open, AgentAction.call("open_url", map("url", "https://en.wikipedia.org/wiki/Java"), ""), 0, 0, 0).verdict);
        assertEquals(PermissionGateway.Verdict.REQUIRE_APPROVAL,
            scoped.evaluate(AgentMode.RESEARCH, open, AgentAction.call("open_url", map("url", "https://evil.example/"), ""), 0, 0, 0).verdict);
    }

    static void testEndToEndResearchAgent() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        AgentAuditLog audit = new AgentAuditLog(null);
        List<String> executed = new ArrayList<>();

        AgentController.Planner planner = new AgentController.Planner() {
            int step = 0;
            @Override public AgentAction nextAction(String goal, AgentMode mode, ToolRegistry r, AgentMemory mem) {
                if (step == 0) { step++; return AgentAction.call("open_url", map("url", "https://en.wikipedia.org/wiki/Android"), "Open source"); }
                if (step == 1) { step++; return AgentAction.call("read_page", Collections.emptyMap(), "Read source"); }
                return AgentAction.finish("Android is a mobile operating system.", "Complete");
            }
        };

        AgentController.Executor executor = (action, mem) -> {
            executed.add(action.tool);
            if ("read_page".equals(action.tool)) {
                mem.addCitation("https://en.wikipedia.org/wiki/Android", "Android - Wikipedia", "Mobile OS");
                return "Android is a mobile operating system.";
            }
            return "Opened";
        };

        AgentController controller = new AgentController(reg, gw, planner, executor, (t, a, r) -> false, audit, null);
        AgentController.Result res = controller.run("Research Android", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEquals("completed", res.status);
        assertEquals(2, res.stepsExecuted);
        assertTrue(res.report.contains("Sources"));
        assertTrue(res.report.contains("https://en.wikipedia.org/wiki/Android"));
        assertEquals(Arrays.asList("open_url", "read_page"), executed);
        assertTrue(audit.entries().size() == 3);
    }

    static void testAgentActionParserAndGuards() {
        AgentAction fenced = AgentActionParser.parse(
            "<think>Need to read page first.</think>\n```json\n{\"action\":\"extract_links\",\"args\":{},\"thought\":\"find refs\"}\n```");
        assertTrue(!fenced.complete);
        assertEquals("extract_links", fenced.tool);
        assertEquals("find refs", fenced.thought);

        AgentAction alt = AgentActionParser.parse("{\"tool\":\"open_url\",\"arguments\":{\"url\":\"https://example.com\"}}");
        assertEquals("open_url", alt.tool);
        assertEquals("https://example.com", alt.args.get("url"));

        AgentAction done = AgentActionParser.parse("<think>All set</think>{\"complete\":true,\"final_answer\":\"**Summary** ready.\"}");
        assertTrue(done.complete);
        assertEquals("**Summary** ready.", done.finalAnswer);

        AgentAction prose = AgentActionParser.parse("Here are the 3 key points from the article.");
        assertTrue(prose.complete);
        assertEquals("Here are the 3 key points from the article.", prose.finalAnswer);

        assertEquals("Hello world", AgentActionParser.stripThinkTags("<think>internal</think>Hello world"));
        assertEquals("", AgentActionParser.stripThinkTags("<think>still thinking..."));

        assertTrue(AgentActionParser.isSensitiveFormField("user_password"));
        assertTrue(AgentActionParser.isSensitiveFormField("otp_code"));
        assertTrue(AgentActionParser.isSensitiveFormField("creditCardNumber"));
        assertTrue(AgentActionParser.isSensitiveFormField("cvv"));
        assertTrue(AgentActionParser.isSensitiveFormField("login pin"));
        assertTrue(AgentActionParser.isSensitiveFormField("aadhaar_no"));
        assertTrue(!AgentActionParser.isSensitiveFormField("full_name"));
        assertTrue(!AgentActionParser.isSensitiveFormField("shipping_address"));
        assertTrue(!AgentActionParser.isSensitiveFormField("opinion"));

        AgentAction linkAct = AgentActionParser.chooseOfflineAction("extract all links", "https://example.com", 1, 0, new AgentMemory());
        assertEquals("extract_links", linkAct.tool);
        AgentAction tabAct = AgentActionParser.chooseOfflineAction("compare open tabs", "https://example.com", 3, 0, new AgentMemory());
        assertEquals("list_tabs", tabAct.tool);
        AgentAction tableAct = AgentActionParser.chooseOfflineAction("extract price table", "https://example.com", 1, 0, new AgentMemory());
        assertEquals("extract_table", tableAct.tool);
        AgentAction dlAct = AgentActionParser.chooseOfflineAction("check my downloads", "", 0, 0, new AgentMemory());
        assertEquals("get_download_status", dlAct.tool);
        AgentAction webAct = AgentActionParser.chooseOfflineAction("best privacy phone 2026", "", 0, 0, new AgentMemory());
        assertEquals("search_web", webAct.tool);
    }

    static void testApprovalDeniedAndCancel() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = PermissionGateway.defaultFor(AgentMode.RESEARCH);
        AgentAuditLog audit = new AgentAuditLog(null);
        List<String> executed = new ArrayList<>();

        AgentController controller = new AgentController(reg, gw,
            (g, m, r, mem) -> AgentAction.call("request_download", map("url", "https://example.com/v.mp4"), "Download"),
            (a, mem) -> { executed.add(a.tool); return "ok"; },
            (t, a, r) -> false, audit, null);
        AgentController.Result res = controller.run("Download", AgentMode.RESEARCH, new AgentCancellationToken());
        assertTrue(executed.isEmpty());
        assertTrue(audit.entries().stream().anyMatch(e -> "REJECTED".equals(e.decision)));

        AgentCancellationToken cancel = new AgentCancellationToken();
        cancel.cancel();
        AgentController.Result cancelled = controller.run("Cancelled task", AgentMode.RESEARCH, cancel);
        assertEquals("cancelled", cancelled.status);
    }

    static void testSmartModelRouter() {
        // Private browsing MUST NEVER route to cloud
        SmartModelRouter.Context priv = new SmartModelRouter.Context(true, false, true, true, false, false, false, true);
        assertEquals(SmartModelRouter.Target.LOCAL_MODEL,
            SmartModelRouter.route(SmartModelRouter.RoutingMode.CLOUD_ONLY, priv));
        assertEquals(SmartModelRouter.Target.LOCAL_MODEL,
            SmartModelRouter.route(SmartModelRouter.RoutingMode.HYBRID, priv));

        // Local file in CLOUD_ONLY must require explicit consent
        SmartModelRouter.Context localFile = new SmartModelRouter.Context(false, true, false, true, false, false, false, false);
        assertEquals(SmartModelRouter.Target.REQUIRE_CLOUD_CONSENT,
            SmartModelRouter.route(SmartModelRouter.RoutingMode.CLOUD_ONLY, localFile));

        // Battery saver on low battery stays deterministic offline
        SmartModelRouter.Context lowBatt = new SmartModelRouter.Context(false, false, true, true, true, false, false, false);
        assertEquals(SmartModelRouter.Target.OFFLINE_DETERMINISTIC,
            SmartModelRouter.route(SmartModelRouter.RoutingMode.BATTERY_SAVER, lowBatt));

        // Hybrid complex reasoning asks cloud consent before falling back
        SmartModelRouter.Context complex = new SmartModelRouter.Context(false, false, true, true, false, false, false, true);
        assertEquals(SmartModelRouter.Target.REQUIRE_CLOUD_CONSENT,
            SmartModelRouter.route(SmartModelRouter.RoutingMode.HYBRID, complex));
    }

    static void testSkillRegistry() {
        SkillRegistry reg = new SkillRegistry();
        assertTrue(reg.all().size() == 11);
        assertTrue(reg.get("web_research").allowedTools.contains("export_report"));
        assertTrue(!reg.get("file_org").allowedTools.contains("delete_file"));
    }

    static void testResourceManagerAndStudio() {
        // Turbo must still pause under severe thermal throttling or low memory
        ResourceManager.Budget thermal = ResourceManager.computeBudget(
            ResourceManager.Mode.TURBO, 3000, 8, 80, false, true, false);
        assertTrue(!thermal.allowInference && thermal.unloadIdleModel);

        ResourceManager.Budget lowMem = ResourceManager.computeBudget(
            ResourceManager.Mode.TURBO, 200, 8, 90, true, false, true);
        assertTrue(!lowMem.allowInference && lowMem.maxThreads == 1);

        ResourceManager.Budget eco = ResourceManager.computeBudget(
            ResourceManager.Mode.ECO, 2500, 8, 70, false, false, false);
        assertTrue(eco.allowInference && eco.unloadIdleModel && eco.maxContextTokens == 1024);

        AgentStudio studio = new AgentStudio();
        assertTrue(studio.all().size() == 8);
        assertTrue(studio.get("shopping").allowsTool("compare_pages"));
        assertTrue(!studio.get("shopping").allowsTool("submit_form"));
    }

    static void testServerGuard() {
        String token = DevOsServerGuard.generateToken();
        assertTrue(token.startsWith("dvs_") && token.length() >= 32);
        DevOsServerGuard guard = new DevOsServerGuard(token, 2, false);
        assertTrue(guard.isClientAllowed("127.0.0.1"));
        assertTrue(!guard.isClientAllowed("192.168.1.42"));
        assertTrue(guard.isAuthorized("Bearer " + token));
        assertTrue(!guard.isAuthorized("Bearer wrong"));
        assertTrue(guard.allowRequest(1000L));
        assertTrue(guard.allowRequest(2000L));
        assertTrue(!guard.allowRequest(3000L));
        assertTrue(guard.allowRequest(62_000L));
    }

    static Map<String, String> map(String k, String v) {
        Map<String, String> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    static void assertTrue(boolean cond) {
        if (!cond) throw new AssertionError("Expected true");
    }

    static void assertEquals(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected <" + expected + "> but got <" + actual + ">");
        }
    }
}
