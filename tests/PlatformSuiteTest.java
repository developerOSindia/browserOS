package in.devos.browser;

import in.devos.browser.agent.AgentInbox;
import in.devos.browser.ai.NativeInferenceRuntime;
import in.devos.browser.automation.WorkflowEngine;
import in.devos.browser.connectivity.DeviceMeshRegistry;
import in.devos.browser.connectivity.DropProtocol;
import in.devos.browser.connectivity.WebDavSyncPlan;
import in.devos.browser.engine.BrowserProfile;
import in.devos.browser.engine.WorkspaceManager;
import in.devos.browser.extensions.updater.CatalogVerifier;
import in.devos.browser.knowledge.DocumentExtractor;
import in.devos.browser.knowledge.LocalRagEngine;
import in.devos.browser.privacy.FilterSubscriptionManager;

import java.nio.charset.StandardCharsets;
import java.util.*;

public final class PlatformSuiteTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        testFilterSubscriptions();
        testNativeInferenceContract();
        testDocumentExtractorAndRag();
        testWorkflowEngine();
        testAgentInbox();
        testCatalogVerifier();
        testDropAndWebDavAndMesh();
        testProfilesAndWorkspaces();
        testSecurityAuditRegressions();
        System.out.println("Platform v1.0-v2.0 checks passed");
    }

    private static void testSecurityAuditRegressions() {
        // SSRF numeric/hex/octal/CGNAT/nip.io bypasses
        String[] blockedUrls = {
            "https://100.64.0.1/api",
            "https://0.1.2.3/api",
            "https://2130706433/api",
            "https://0x7f000001/api",
            "https://127.1/api",
            "https://0177.0.0.1/api",
            "https://127.0.0.1.nip.io/api",
            "https://localtest.me/api"
        };
        for (String u : blockedUrls) {
            check(!in.devos.browser.privacy.PrivacyEngine.isPublicHttpsUrl(u), "SSRF URL must be blocked: " + u);
        }
        // CSS backslash escapes and image-set()
        boolean caughtEscape = false;
        try {
            in.devos.browser.extensions.sandbox.ExtensionSandbox.sanitizeCss("body{background:\\75rl(https://evil.test)}");
        } catch (IllegalArgumentException e) { caughtEscape = true; }
        check(caughtEscape, "CSS backslash escape must be rejected");
        boolean caughtImgSet = false;
        try {
            in.devos.browser.extensions.sandbox.ExtensionSandbox.sanitizeCss("body{background:image-set(\"https://evil.test/a.png\" 1x)}");
        } catch (IllegalArgumentException e) { caughtImgSet = true; }
        check(caughtImgSet, "CSS image-set() must be rejected");
    }

    private static void testFilterSubscriptions() {
        FilterSubscriptionManager mgr = new FilterSubscriptionManager();
        String v1 = "# header\n||ads.example.com^\nbad.tracker.net\n<script>alert(1)</script>\n";
        String sha1 = FilterSubscriptionManager.sha256Hex(v1.getBytes(StandardCharsets.UTF_8));
        check(!mgr.applyUpdate("sub1", "1.0", v1, "0000000000000000000000000000000000000000000000000000000000000000", 100),
                "bad sha256 must fail");
        check(mgr.applyUpdate("sub1", "1.0", v1, sha1, 100), "valid v1 update should apply");
        check(mgr.isBlockedDomain("ads.example.com"), "exact match blocked");
        check(mgr.isBlockedDomain("sub.ads.example.com"), "subdomain boundary blocked");
        check(!mgr.isBlockedDomain("notads.example.com"), "partial label must not match");
        check(!mgr.isBlockedDomain("good.org"), "clean host allowed");

        String v2 = "other.blocked.org\n";
        check(mgr.applyUpdate("sub1", "2.0", v2, null, 200), "v2 update should apply");
        check(mgr.isBlockedDomain("other.blocked.org"), "v2 domain blocked");
        check(!mgr.isBlockedDomain("ads.example.com"), "v1 replaced atomically");
        check(mgr.rollback("sub1"), "rollback should succeed");
        check(mgr.isBlockedDomain("ads.example.com"), "v1 restored after rollback");

        mgr.setSiteProtection("bank.example", FilterSubscriptionManager.ProtectionLevel.OFF);
        check(mgr.getSiteProtection("bank.example") == FilterSubscriptionManager.ProtectionLevel.OFF, "site override stored");
        check(mgr.getSiteProtection("unknown.example") == FilterSubscriptionManager.ProtectionLevel.BALANCED, "default balanced");
    }

    private static void testNativeInferenceContract() {
        NativeInferenceRuntime rt = new NativeInferenceRuntime.UnavailableEmbeddedRuntime();
        check(!rt.isAvailable(), "unavailable runtime must report false");
        check(rt.backendType() == NativeInferenceRuntime.BackendType.UNAVAILABLE, "backend type UNAVAILABLE");
        check(!rt.loadModel(new NativeInferenceRuntime.ModelConfig("/tmp/m.gguf", 2048, 4, false)), "load must fail honestly");
        final boolean[] errored = {false};
        rt.generateStream("hi", 32, 0.2, new NativeInferenceRuntime.TokenListener() {
            @Override public void onToken(String token) { throw new AssertionError("must not emit fake token"); }
            @Override public void onComplete(NativeInferenceRuntime.BenchmarkResult stats) { throw new AssertionError("must not complete"); }
            @Override public void onError(String message) { errored[0] = message != null && message.contains("NDK"); }
        });
        check(errored[0], "must report honest NDK error");

        NativeInferenceRuntime.BenchmarkResult br = new NativeInferenceRuntime.BenchmarkResult(500, 120, 40, 2000);
        check(Math.abs(br.tokensPerSecond - 20.0) < 0.01, "tps calculation accurate");
    }

    private static void testDocumentExtractorAndRag() {
        DocumentExtractor.ExtractedDoc html = DocumentExtractor.extract("page.html",
                "<html><head><title>Solar Guide</title><script>evil()</script></head><body><h1>Panels</h1><p>Monocrystalline solar panels achieve high efficiency.</p></body></html>");
        check("Solar Guide".equals(html.title), "html title extracted");
        check(!html.text.contains("evil"), "script stripped");
        check(html.text.contains("Monocrystalline"), "body preserved");

        DocumentExtractor.ExtractedDoc csv = DocumentExtractor.extract("data.csv",
                "item,price\nPhone,499\nCase,19\n");
        check(csv.text.contains("item: Phone | price: 499"), "csv normalized");

        LocalRagEngine rag = new LocalRagEngine(200);
        rag.indexDocument("doc1", "Solar Guide", "https://example.org/solar", html.text);
        rag.indexDocument("doc2", "Cooking", "https://example.org/cook", "Boil pasta for ten minutes with salt.");
        List<LocalRagEngine.Hit> hits = rag.search("solar efficiency", 2);
        check(!hits.isEmpty() && hits.get(0).chunk.docId.equals("doc1"), "relevant doc ranked first");
        check(rag.buildGroundedContext("solar", 1).contains("https://example.org/solar"), "citation URL included");
        rag.removeDocument("doc1");
        check(rag.search("solar", 2).isEmpty(), "removed doc no longer returned");
    }

    private static void testWorkflowEngine() {
        WorkflowEngine engine = new WorkflowEngine();
        WorkflowEngine.Workflow bad = new WorkflowEngine.Workflow("bad", "Bad", WorkflowEngine.TriggerType.MANUAL, 60,
                Collections.singletonList(new WorkflowEngine.Step("s1", WorkflowEngine.ActionType.RUN_AI, "bash rm -rf /", false, 0)),
                Collections.emptyMap(), 1);
        check(WorkflowEngine.validate(bad) != null, "shell step must be rejected");

        WorkflowEngine.Workflow tpl = WorkflowEngine.builtInTemplates().get(2); // includes approval step
        WorkflowEngine.RunResult dry = engine.run(tpl, true, true, null);
        check(dry.ok && dry.dryRun && dry.status == WorkflowEngine.RunResult.Status.SIMULATED && dry.trace.size() == tpl.steps.size(),
                "dry run reports SIMULATED");

        WorkflowEngine.RunResult liveUnavail = engine.run(tpl, false, true, null);
        check(!liveUnavail.ok && liveUnavail.status == WorkflowEngine.RunResult.Status.UNSUPPORTED,
                "live execution without executor reports UNSUPPORTED");

        WorkflowEngine.RunResult paused = engine.run(tpl, false, false, (s, v) -> "noted");
        check(!paused.ok && paused.pausedForApproval && paused.status == WorkflowEngine.RunResult.Status.PENDING_APPROVAL,
                "approval gate pauses workflow");

        WorkflowEngine.RunResult ran = engine.run(tpl, false, true, (s, v) -> "ok:" + s.target);
        check(ran.ok && !ran.pausedForApproval && ran.status == WorkflowEngine.RunResult.Status.EXECUTED && ran.trace.size() == tpl.steps.size(),
                "approved workflow completes");

        AgentInbox inboxCheck = new AgentInbox();
        inboxCheck.add(AgentInbox.Category.WORKFLOW_SIMULATION, "sim", "dry run", "", 1);
        inboxCheck.add(AgentInbox.Category.UNSUPPORTED_TASK, "unsup", "no live executor", "", 2);
        check(inboxCheck.list(AgentInbox.Category.WORKFLOW_SIMULATION, "", false).size() == 1, "simulation category works");
        check(inboxCheck.list(AgentInbox.Category.UNSUPPORTED_TASK, "", false).size() == 1, "unsupported category works");
    }

    private static void testAgentInbox() {
        AgentInbox inbox = new AgentInbox();
        AgentInbox.Item a = inbox.add(AgentInbox.Category.REPORT, "Research complete", "3 sources cited", "https://example.org", 1000);
        inbox.add(AgentInbox.Category.PENDING_APPROVAL, "Approve upload", "Confirm MCP call", "", 2000);
        check(inbox.unreadCount() == 2, "two unread items");
        check(inbox.markRead(a.id) && inbox.unreadCount() == 1, "markRead decrements unread");
        check(inbox.list(AgentInbox.Category.REPORT, "sources", false).size() == 1, "search+filter works");
        check(inbox.archive(a.id) && inbox.list(AgentInbox.Category.REPORT, "", false).isEmpty(), "archive hides item");
    }

    private static void testCatalogVerifier() {
        byte[] payload = "{\"id\":\"demo\"}".getBytes(StandardCharsets.UTF_8);
        String sha = FilterSubscriptionManager.sha256Hex(payload);
        CatalogVerifier.Entry ok = new CatalogVerifier.Entry("browseros.demo", "extensions", "Demo", "1.0.0",
                "MIT", "https://github.com/example/demo.zip", sha);
        check(CatalogVerifier.validateEntry(ok) == null, "valid catalog entry passes");
        check(CatalogVerifier.verifyPayloadDigest(payload, sha), "digest verifies");

        CatalogVerifier.Entry http = new CatalogVerifier.Entry("browseros.demo", "extensions", "Demo", "1.0.0",
                "MIT", "http://insecure.example/demo.zip", sha);
        check(CatalogVerifier.validateEntry(http) != null, "http catalog URL rejected");
    }

    private static void testDropAndWebDavAndMesh() {
        DropProtocol drop = new DropProtocol();
        byte[] data = "hello browserOS".getBytes(StandardCharsets.UTF_8);
        String sha = FilterSubscriptionManager.sha256Hex(data);
        DropProtocol.TransferOffer offer = drop.receiveOffer("t1", "dev1", "Laptop", "../../evil/report.pdf", data.length, sha, false);
        check("report.pdf".equals(offer.fileName), "traversal stripped from filename");
        check(!drop.completeWithPayload("t1", data), "cannot complete before explicit approval");
        check(drop.approve("t1"), "approval succeeds");
        check(!drop.completeWithPayload("t1", "corrupt".getBytes(StandardCharsets.UTF_8)), "bad sha fails");
        check(drop.history().get(0).status == DropProtocol.Status.FAILED, "status marked FAILED");

        DropProtocol.TransferOffer offer2 = drop.receiveOffer("t2", "dev1", "Laptop", "ok.txt", data.length, sha, true);
        drop.approve(offer2.id);
        check(drop.completeWithPayload(offer2.id, data), "valid approved transfer completes");
        check(DropProtocol.isValidPairingPin("482910") && !DropProtocol.isValidPairingPin("abc"), "pairing pin validated");

        check(!WebDavSyncPlan.isSyncAllowed(WebDavSyncPlan.Scope.API_KEYS), "API keys excluded from sync");
        check(!WebDavSyncPlan.isSyncAllowed(WebDavSyncPlan.Scope.PRIVATE_HISTORY), "private history excluded");
        check(!WebDavSyncPlan.isSyncAllowed(WebDavSyncPlan.Scope.SESSION_COOKIES), "cookies excluded");
        check(WebDavSyncPlan.isSyncAllowed(WebDavSyncPlan.Scope.BOOKMARKS), "bookmarks allowed");
        WebDavSyncPlan.SyncItem conflict = new WebDavSyncPlan.SyncItem(WebDavSyncPlan.Scope.NOTES, "/notes.md", 200, 210, "a", "b");
        check(WebDavSyncPlan.evaluate(conflict, 100) == WebDavSyncPlan.ConflictState.CONFLICT, "conflict detected");

        DeviceMeshRegistry mesh = new DeviceMeshRegistry();
        mesh.pairDevice(new DeviceMeshRegistry.Device("pc1", "Home PC", DeviceMeshRegistry.DeviceType.DESKTOP,
                "https://pc.local:11434", true, true, Collections.singletonList("qwen2.5:3b"), 500));
        check(mesh.listTrusted().size() == 1, "device paired");
        check(mesh.revokeTrust("pc1") && mesh.listTrusted().isEmpty(), "trust revoked");
    }

    private static void testProfilesAndWorkspaces() {
        List<BrowserProfile> profiles = BrowserProfile.defaults();
        check(profiles.size() == 5, "five default profiles");
        BrowserProfile priv = profiles.get(4);
        check(priv.isolationLevel == BrowserProfile.IsolationLevel.PROCESS_ISOLATED, "private is process-isolated");
        BrowserProfile work = profiles.get(1);
        check(work.isolationLevel == BrowserProfile.IsolationLevel.LOGICAL_ONLY, "work honestly marked logical-only");
        check(work.isolationDisclosure().contains("shares cookies"), "honest cookie disclosure");

        WorkspaceManager wm = new WorkspaceManager();
        wm.create("ws1", "Research AI", "research");
        wm.addTab("ws1", "https://example.org/paper");
        wm.setNotes("ws1", "Compare local inference latency");
        String md = wm.exportMarkdown("ws1");
        check(md.contains("# Research AI") && md.contains("https://example.org/paper") && md.contains("latency"),
                "workspace markdown export valid");
    }
}
