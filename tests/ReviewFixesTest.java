package in.devos.browser;

import in.devos.browser.agent.*;
import in.devos.browser.automation.WorkflowEngine;
import in.devos.browser.engine.PageWatchStore;
import in.devos.browser.privacy.PinnedHttpsClient;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.privacy.ZeroHistoryCoordinator;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocketFactory;

/**
 * Pure-JVM regression tests covering all 6 review-fix areas:
 * 1. Strict JsActionOutcome JSON parsing (anti-spoof, unknown status, no retry on side effects)
 * 2. PageWatchStore lifecycle, concurrency (delete/disable/privacy/generation/cap races), serialization
 * 3. PinnedHttpsClient layered-socket peer verification, DNS-rebinding, redirects, hostname checks
 * 4. NavigationTracker search registration race, old finish callback race, exact one-time grant
 * 5. WorkflowEngine checkpoint resume, crash recovery classification, non-retry on side effects
 * 6. PermissionGateway empty restricted fail-closed, domain validation/normalization, one-time approval
 */
public final class ReviewFixesTest {
    public static void main(String[] args) throws Exception {
        testJsActionOutcomeAndNoDuplicateRetry();
        testPageWatchLifecycleCapsAndComparison();
        testPageWatchConcurrencyRaces();
        testPinnedHttpsDnsRebindingAndRedirects();
        testPinnedSslSocketFactoryLayeredPeerCheck();
        testNavigationTrackerScopingAndPartialRejection();
        testWorkflowApprovalResumeAndSingleUse();
        testWorkflowCrashRecoveryAndAmbiguousSideEffects();
        testWorkflowPhasePersistenceFailClosed();
        testWorkflowClaimRecoveryRaceAndStaleToken();
        testPageWatchPublishAndPrivacyRaces();
        testNavigationTrackerRedirectOrderingAndDispatchGate();
        testBotMemoryPrivacyConcurrencyAndNoLostUpdates();
        testPermissionGatewayHardScopeAndHandoffChain();
        testPermissionGatewayRealTaskScope();
        testOneTimeOutOfScopeApprovalAndSearchScope();
        testZeroHistoryCoordinatorBoundaryRace();
        testAgentInboxManualWipeAndToggleRaces();
        System.out.println("All review-fix regression suites passed");
    }

    // ---- 1. Strict JS Action Outcome & No Retry ----

    private static void testJsActionOutcomeAndNoDuplicateRetry() {
        JsActionOutcome objOk = JsActionOutcome.parse("{\"ok\":true,\"status\":\"executed\",\"msg\":\"Clicked Submit\"}");
        assertEq(JsActionOutcome.Kind.EXECUTED, objOk.kind, "Raw JSON object executed");
        assertTrue(objOk.toToolResult().isOk(), "Executed maps to OK");

        JsActionOutcome quotedOk = JsActionOutcome.parse("\"{\\\"ok\\\":true,\\\"status\\\":\\\"executed\\\",\\\"msg\\\":\\\"Filled Name\\\"}\"");
        assertEq(JsActionOutcome.Kind.EXECUTED, quotedOk.kind, "JSON-encoded string executed");
        assertEq("Filled Name", quotedOk.message, "Unescaped message");

        JsActionOutcome unicodeOk = JsActionOutcome.parse("\"{\\\"ok\\\":true,\\\"status\\\":\\\"executed\\\",\\\"msg\\\":\\\"\\u091c\\u092e\\u093e\\\"}\"");
        assertEq(JsActionOutcome.Kind.EXECUTED, unicodeOk.kind, "Unicode double-encoded string executed");
        assertEq("\u091c\u092e\u093e", unicodeOk.message, "Unicode decoded properly");

        JsActionOutcome spoofedMsg = JsActionOutcome.parse("{\"msg\":\"\\\"ok\\\":true\",\"ok\":false,\"status\":\"failed\"}");
        assertEq(JsActionOutcome.Kind.FAILED, spoofedMsg.kind, "Spoofed ok:true inside msg must NOT succeed");
        assertTrue(!spoofedMsg.ok && !spoofedMsg.toToolResult().retryable, "Spoofed msg fails without retry");

        JsActionOutcome missingOk = JsActionOutcome.parse("{\"msg\":\"{\\\"ok\\\":true}\"}");
        assertEq(JsActionOutcome.Kind.PARSE_ERROR, missingOk.kind, "Missing top-level ok -> PARSE_ERROR");

        JsActionOutcome trailing = JsActionOutcome.parse("{\"ok\":true,\"status\":\"executed\"} trailing");
        assertEq(JsActionOutcome.Kind.PARSE_ERROR, trailing.kind, "Trailing garbage rejected");

        JsActionOutcome dupKey = JsActionOutcome.parse("{\"ok\":false,\"ok\":true,\"status\":\"executed\"}");
        assertEq(JsActionOutcome.Kind.PARSE_ERROR, dupKey.kind, "Duplicate key rejected");

        JsActionOutcome unknownStatus = JsActionOutcome.parse("{\"ok\":true,\"status\":\"partial\",\"msg\":\"maybe\"}");
        assertEq(JsActionOutcome.Kind.PARSE_ERROR, unknownStatus.kind, "Unknown status rejected as PARSE_ERROR");
        assertTrue(!unknownStatus.toToolResult().isOk() && !unknownStatus.toToolResult().retryable, "Unknown status fails without retry");

        JsActionOutcome contradictory = JsActionOutcome.parse("{\"ok\":false,\"status\":\"executed\",\"msg\":\"oops\"}");
        assertEq(JsActionOutcome.Kind.PARSE_ERROR, contradictory.kind, "Contradictory ok=false with status=executed rejected");

        JsActionOutcome blocked = JsActionOutcome.parse("{\"ok\":false,\"status\":\"blocked\",\"msg\":\"Sensitive field\"}");
        assertEq(JsActionOutcome.Kind.BLOCKED, blocked.kind, "Blocked kind");
        ToolResult blockedRes = blocked.toToolResult();
        assertEq(ToolResult.Status.DENIED, blockedRes.status, "Blocked maps to DENIED");
        assertTrue(!blockedRes.retryable, "Blocked never retryable");

        JsActionOutcome stale = JsActionOutcome.parse("{\"ok\":false,\"status\":\"stale\",\"msg\":\"Observation mismatch\"}");
        assertEq(JsActionOutcome.Kind.STALE, stale.kind, "Stale kind");
        assertTrue(!stale.toToolResult().retryable, "Stale never retryable");

        JsActionOutcome missing = JsActionOutcome.parse("{\"ok\":false,\"status\":\"missing\",\"msg\":\"Element 7 not found\"}");
        assertEq(JsActionOutcome.Kind.MISSING, missing.kind, "Missing kind");
        assertTrue(!missing.toToolResult().retryable, "Missing never retryable");

        JsActionOutcome failed = JsActionOutcome.parse("{\"ok\":false,\"status\":\"failed\",\"msg\":\"Detached\"}");
        assertEq(JsActionOutcome.Kind.FAILED, failed.kind, "Failed kind");
        assertTrue(!failed.toToolResult().retryable, "Failed never retryable");

        for (String bad : Arrays.asList(null, "", "null", "undefined", "not-json", "{\"ok\":\"maybe\"}", "\"plain text\"")) {
            JsActionOutcome p = JsActionOutcome.parse(bad);
            assertEq(JsActionOutcome.Kind.PARSE_ERROR, p.kind, "Bad payload -> PARSE_ERROR: " + bad);
            ToolResult r = p.toToolResult();
            assertTrue(!r.isOk() && !r.retryable, "Parse error must fail WITHOUT retry: " + bad);
        }

        // Verify AgentController does NOT retry click_element when bridge returns PARSE_ERROR
        AtomicInteger calls = new AtomicInteger(0);
        AtomicInteger stepIdx = new AtomicInteger(0);
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway gw = new PermissionGateway(5, 10_000L, 2, null, null, 3, 2000, null, true);
        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(gw)
            .planner((g, m, r, mem) -> stepIdx.getAndIncrement() == 0
                ? AgentAction.call("click_element", Collections.singletonMap("id", "1"), "tap")
                : AgentAction.finish("done", "ok"))
            .executor((act, mem, tok) -> {
                calls.incrementAndGet();
                return JsActionOutcome.parse("corrupted-output").toToolResult();
            })
            .approvalHandler((req, tok) -> true)
            .contextProvider(() -> new AgentController.PageContext("https://example.org", "o1"))
            .build();
        ctrl.run("click once", AgentMode.COPILOT, new AgentCancellationToken());
        assertEq(1, calls.get(), "Parse error on side-effect click must NOT retry");
    }

    // ---- 2. Page Watch Lifecycle, Caps, Concurrency & Change Detection ----

    private static void testPageWatchLifecycleCapsAndComparison() {
        PageWatchStore.Watch w1 = new PageWatchStore.Watch(
            "w1", 1, "Docs\tMain", "https://example.org/docs", 15, true, true,
            PageWatchStore.ScheduleState.ACTIVE, "", 0L, "", 0, "", 3L);
        assertEq(60, w1.intervalMinutes, "Clamped to 60m to match 24/day cap");
        assertEq(24, w1.maxChecksPerDay(), "Max 24/day at 60m");

        int slot2 = PageWatchStore.allocateUniqueSlot(Collections.singletonList(w1));
        assertEq(2, slot2, "Unique slot avoids collision with w1");
        PageWatchStore.Watch w2 = new PageWatchStore.Watch(
            "w2", slot2, "News", "https://example.org/news", 360, false, true,
            PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, "");
        assertEq(4, w2.maxChecksPerDay(), "Max 4/day at 360m");
        assertTrue(w2.statusLabel().contains("DISABLED"), "Disabled watch says DISABLED");

        PageWatchStore.Watch failed = w1.withScheduleState(PageWatchStore.ScheduleState.SCHEDULE_FAILED);
        assertTrue(failed.statusLabel().contains("SCHEDULE FAILED") && !failed.statusLabel().contains("ACTIVE"),
            "Schedule failure never displayed as ACTIVE");

        PageWatchStore.Watch zh = w1.withScheduleState(PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY);
        assertTrue(zh.statusLabel().contains("NOT SCHEDULED") && !zh.statusLabel().contains("REMINDER_ONLY"),
            "Zero History never claims REMINDER_ONLY");

        // Baseline -> Unchanged -> Changed -> Failed -> Unsupported -> Daily Cap
        String day = "2026-12-28";
        PageWatchStore.EvaluatedCheck base = PageWatchStore.evaluateCheck(
            w1, PageWatchStore.CheckOutcome.UNCHANGED, "Docs v1", "HTTP 200", day, 100L);
        assertEq(PageWatchStore.CheckOutcome.INITIAL_BASELINE, base.outcome, "First check is INITIAL_BASELINE");
        assertEq("Docs v1", base.updated.lastTitle, "Baseline title persisted");
        assertEq(1, base.updated.checksToday, "Daily counter incremented");

        PageWatchStore.EvaluatedCheck same = PageWatchStore.evaluateCheck(
            base.updated, PageWatchStore.CheckOutcome.UNCHANGED, "Docs v1", "HTTP 200", day, 200L);
        assertEq(PageWatchStore.CheckOutcome.UNCHANGED, same.outcome, "Same title is UNCHANGED");
        assertEq(2, same.updated.checksToday, "Count increments");

        PageWatchStore.EvaluatedCheck diff = PageWatchStore.evaluateCheck(
            same.updated, PageWatchStore.CheckOutcome.UNCHANGED, "Docs v2", "HTTP 200", day, 300L);
        assertEq(PageWatchStore.CheckOutcome.CHANGED, diff.outcome, "Different title is CHANGED");
        assertTrue(diff.detail.contains("Docs v1") && diff.detail.contains("Docs v2"), "Diff reports old & new");

        PageWatchStore.EvaluatedCheck err = PageWatchStore.evaluateCheck(
            diff.updated, PageWatchStore.CheckOutcome.FAILED, "", "HTTP 503", day, 400L);
        assertEq(PageWatchStore.CheckOutcome.FAILED, err.outcome, "Failed preserved");
        assertEq("Docs v2", err.updated.lastTitle, "Failed check preserves prior baseline");

        PageWatchStore.EvaluatedCheck noTitle = PageWatchStore.evaluateCheck(
            err.updated, PageWatchStore.CheckOutcome.UNCHANGED, "", "No title", day, 500L);
        assertEq(PageWatchStore.CheckOutcome.UNSUPPORTED, noTitle.outcome, "Missing HTML title is UNSUPPORTED");

        PageWatchStore.Watch atCap = new PageWatchStore.Watch(
            "wcap", 3, "Cap", "https://example.org", 60, true, true,
            PageWatchStore.ScheduleState.ACTIVE, "T", 500L, day, 24, "UNCHANGED");
        assertTrue(!atCap.canRunCheck(day), "25th check same UTC day blocked");
        assertTrue(atCap.canRunCheck("2026-12-29"), "Resets on next UTC day");

        // Round-trip 14-field serialization with tab escaping and generation
        String enc = PageWatchStore.serialize(w1);
        PageWatchStore.Watch dec = PageWatchStore.deserialize(enc);
        assertTrue(dec != null, "Deserialized watch non-null");
        assertEq(w1.label, dec.label, "Escaped tab in label preserved");
        assertEq(w1.jobSlot, dec.jobSlot, "Job slot preserved");
        assertEq(w1.scheduleState, dec.scheduleState, "Schedule state preserved");
        assertEq(3L, dec.configGeneration, "Config generation preserved");

        // Legacy 13-field record deserializes cleanly with default generation 1
        String legacy = "wleg\t5\tLegacy\thttps://example.org\t60\t1\t1\tACTIVE\tOld\t10\t2026-12-28\t1\tUNCHANGED";
        PageWatchStore.Watch legDec = PageWatchStore.deserialize(legacy);
        assertTrue(legDec != null && legDec.configGeneration == 1L, "Legacy 13-field watch loads cleanly");
    }

    private static void testPageWatchConcurrencyRaces() throws Exception {
        PageWatchStore.WatchCoordinator coord = new PageWatchStore.WatchCoordinator();
        AtomicReference<List<PageWatchStore.Watch>> db = new AtomicReference<>(new ArrayList<>());
        AtomicBoolean bgAllowed = new AtomicBoolean(true);
        List<Integer> cancelledSlots = Collections.synchronizedList(new ArrayList<>());
        PageWatchStore.BackingStore store = new PageWatchStore.BackingStore() {
            @Override public List<PageWatchStore.Watch> load() { return new ArrayList<>(db.get()); }
            @Override public void save(List<PageWatchStore.Watch> watches) { db.set(new ArrayList<>(watches)); }
        };
        PageWatchStore.PrivacyPolicy policy = bgAllowed::get;
        PageWatchStore.SchedulerPort scheduler = new PageWatchStore.SchedulerPort() {
            @Override public PageWatchStore.ScheduleState schedule(PageWatchStore.Watch watch) {
                return PageWatchStore.ScheduleState.ACTIVE;
            }
            @Override public void cancelSlot(int jobSlot) { cancelledSlots.add(jobSlot); }
        };
        String day = "2026-12-28";

        // 1. Delete vs running check: deleted watch MUST NOT be resurrected
        PageWatchStore.Watch wa = coord.addWatch(store, new PageWatchStore.Watch(
            "wa", 1, "Watch A", "https://example.org/a", 60, true, true,
            PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""), policy, scheduler);
        PageWatchStore.CheckSnapshot snapA = coord.beginCheck(store, wa.id, day, policy, scheduler);
        assertTrue(snapA.canProceed(), "Snapshot acquired");
        assertTrue(coord.removeWatch(store, wa.id, scheduler), "Watch A removed while check in flight");
        PageWatchStore.CommitResult afterDel = coord.commitCheckResult(
            store, snapA, PageWatchStore.CheckOutcome.UNCHANGED, "Title A", "HTTP 200", day, 100L, policy);
        assertTrue(!afterDel.applied && afterDel.abortReason == PageWatchStore.AbortReason.DELETED,
            "In-flight check must NOT resurrect deleted watch");
        assertTrue(store.load().isEmpty(), "Watch list remains empty");
        assertTrue(cancelledSlots.contains(wa.jobSlot), "Only deleted watch slot cancelled");

        // 2. Disable vs running check + disable/re-enable generation check
        PageWatchStore.Watch wb = coord.addWatch(store, new PageWatchStore.Watch(
            "wb", 1, "Watch B", "https://example.org/b", 60, true, true,
            PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""), policy, scheduler);
        PageWatchStore.CheckSnapshot snapB = coord.beginCheck(store, wb.id, day, policy, scheduler);
        coord.setWatchEnabled(store, wb.id, false, policy, scheduler);
        PageWatchStore.CommitResult afterDis = coord.commitCheckResult(
            store, snapB, PageWatchStore.CheckOutcome.UNCHANGED, "Title B", "HTTP 200", day, 200L, policy);
        assertTrue(!afterDis.applied && afterDis.abortReason == PageWatchStore.AbortReason.DISABLED,
            "In-flight check aborted after disable");
        coord.setWatchEnabled(store, wb.id, true, policy, scheduler);
        PageWatchStore.CommitResult afterReenable = coord.commitCheckResult(
            store, snapB, PageWatchStore.CheckOutcome.UNCHANGED, "Stale B", "HTTP 200", day, 300L, policy);
        assertTrue(!afterReenable.applied && afterReenable.abortReason == PageWatchStore.AbortReason.STALE_GENERATION,
            "Old snapshot aborted after disable+re-enable generation bump");

        // 3. Privacy (Zero History) flipped ON during fetch aborts commit
        PageWatchStore.CheckSnapshot snapZh = coord.beginCheck(store, wb.id, day, policy, scheduler);
        bgAllowed.set(false);
        PageWatchStore.CommitResult afterZh = coord.commitCheckResult(
            store, snapZh, PageWatchStore.CheckOutcome.UNCHANGED, "Should Not Save", "HTTP 200", day, 400L, policy);
        assertTrue(!afterZh.applied && afterZh.abortReason == PageWatchStore.AbortReason.ZERO_HISTORY,
            "Zero History toggled mid-check aborts save & notification");
        assertEq("", store.load().get(0).lastTitle, "Title was NOT persisted under Zero History");

        // 4. Concurrent add of watch C while watch B check commits preserves BOTH with unique slots
        bgAllowed.set(true);
        PageWatchStore.CheckSnapshot snapB2 = coord.beginCheck(store, wb.id, day, policy, scheduler);
        PageWatchStore.Watch wc = coord.addWatch(store, new PageWatchStore.Watch(
            "wc", 1, "Watch C", "https://example.org/c", 60, true, true,
            PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""), policy, scheduler);
        assertTrue(wc.jobSlot != wb.jobSlot, "Concurrent watch gets distinct slot");
        PageWatchStore.CommitResult okB = coord.commitCheckResult(
            store, snapB2, PageWatchStore.CheckOutcome.UNCHANGED, "Title B Fresh", "HTTP 200", day, 500L, policy);
        assertTrue(okB.applied, "Valid check commits");
        assertEq(2, store.load().size(), "Watch C NOT wiped by Watch B commit");

        // 5. Daily cap enforced across concurrent checks at 23/24
        db.set(Collections.singletonList(new PageWatchStore.Watch(
            "wcap", 10, "Cap", "https://example.org/cap", 60, true, true,
            PageWatchStore.ScheduleState.ACTIVE, "T0", 10L, day, 23, "UNCHANGED", 1L)));
        PageWatchStore.CheckSnapshot s1 = coord.beginCheck(store, "wcap", day, policy, scheduler);
        PageWatchStore.CheckSnapshot s2 = coord.beginCheck(store, "wcap", day, policy, scheduler);
        PageWatchStore.CommitResult c1 = coord.commitCheckResult(
            store, s1, PageWatchStore.CheckOutcome.UNCHANGED, "T1", "HTTP 200", day, 600L, policy);
        PageWatchStore.CommitResult c2 = coord.commitCheckResult(
            store, s2, PageWatchStore.CheckOutcome.UNCHANGED, "T2", "HTTP 200", day, 601L, policy);
        assertTrue(c1.applied && !c2.applied && c2.abortReason == PageWatchStore.AbortReason.DAILY_LIMIT_REACHED,
            "Second concurrent check exceeding 24/day blocked atomically");
    }

    // ---- 3. PinnedHttpsClient DNS Rebinding, Layered Socket & Redirects ----

    private static void testPinnedHttpsDnsRebindingAndRedirects() throws Exception {
        InetAddress publicIp = InetAddress.getByAddress("public.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        InetAddress loopbackIp = InetAddress.getByAddress("public.example", new byte[]{127, 0, 0, 1});
        InetAddress cgnatIp = InetAddress.getByAddress("public.example", new byte[]{100, 64, 0, 1});

        assertTrue(PinnedHttpsClient.isPublicAddress(publicIp), "93.184.216.34 is public");
        assertTrue(!PinnedHttpsClient.isPublicAddress(loopbackIp), "127.0.0.1 rejected");
        assertTrue(!PinnedHttpsClient.isPublicAddress(cgnatIp), "CGNAT 100.64.0.1 rejected");

        // Mixed DNS response (one public + one private) must be rejected
        try {
            PinnedHttpsClient.resolveAndVerifyPublic("mixed.example", h -> new InetAddress[]{publicIp, loopbackIp});
            throw new AssertionError("Mixed public+private DNS must fail");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("non-public"), "Rejects mixed DNS");
        }

        // Single-resolution DNS-rebinding immunity: resolver flips to 127.0.0.1 on call #2
        AtomicInteger dnsCalls = new AtomicInteger(0);
        List<String> connectedIps = new ArrayList<>();
        PinnedHttpsClient.DnsResolver flippingDns = host -> {
            if (dnsCalls.incrementAndGet() == 1) return new InetAddress[]{publicIp};
            return new InetAddress[]{loopbackIp};
        };
        PinnedHttpsClient.ConnectionOpener fakeOpener = (url, pinned, expectedHost, ct) -> {
            connectedIps.add(pinned.getHostAddress());
            return new FakeHttpsConn(url, 200, null);
        };
        PinnedHttpsClient.PreparedConnection ok = PinnedHttpsClient.openValidated(
            "https://public.example/api", 1000, 1000, 3, true,
            flippingDns, host -> "public.example".equals(host), fakeOpener);
        assertEq(1, dnsCalls.get(), "DNS must be resolved ONCE per hop");
        assertEq(Collections.singletonList("93.184.216.34"), connectedIps, "Pinned to first public IP");
        assertEq("https://public.example/api", ok.finalUrl, "Final URL matches");

        // Redirect within scope succeeds
        List<String> hopUrls = new ArrayList<>();
        PinnedHttpsClient.ConnectionOpener redirectOkOpener = (url, pinned, expectedHost, ct) -> {
            hopUrls.add(url.toString());
            if (url.toString().equals("https://public.example/start")) {
                return new FakeHttpsConn(url, 302, "https://sub.public.example/end");
            }
            return new FakeHttpsConn(url, 200, null);
        };
        PinnedHttpsClient.PreparedConnection redir = PinnedHttpsClient.openValidated(
            "https://public.example/start", 1000, 1000, 3, true,
            h -> new InetAddress[]{publicIp},
            host -> host.equals("public.example") || host.endsWith(".public.example"),
            redirectOkOpener);
        assertEq("https://sub.public.example/end", redir.finalUrl, "In-scope redirect followed");
        assertEq(2, hopUrls.size(), "Two hops opened");

        // Redirect to out-of-scope, HTTP downgrade, private IP, and CR/LF Location blocked
        for (String badLoc : Arrays.asList(
                "https://evil.example/steal",
                "http://public.example/plain",
                "https://127.0.0.1/admin",
                "https://public.example/ok\r\nX-Injected: 1")) {
            try {
                PinnedHttpsClient.openValidated(
                    "https://public.example/start", 1000, 1000, 3, true,
                    h -> new InetAddress[]{publicIp},
                    host -> host.equals("public.example"),
                    (url, pinned, expectedHost, ct) -> new FakeHttpsConn(url, 302, badLoc));
                throw new AssertionError("Bad redirect must be blocked: " + badLoc);
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Blocked"), "Blocked redirect: " + badLoc);
            }
        }

        // Strict HostnameVerifier rejects wrong hostname and null session
        assertTrue(!PinnedHttpsClient.strictHostnameVerifier("public.example").verify("evil.example", null),
            "Strict verifier rejects wrong host/null session");
    }

    private static void testPinnedSslSocketFactoryLayeredPeerCheck() throws Exception {
        InetAddress publicIp = InetAddress.getByAddress("public.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        InetAddress privateIp = InetAddress.getByAddress("127.0.0.1", new byte[]{127, 0, 0, 1});
        SSLSocketFactory base = HttpsURLConnection.getDefaultSSLSocketFactory();

        // Constructor rejects private pinned IP
        boolean ctorRejected = false;
        try {
            new PinnedHttpsClient.PinnedSslSocketFactory(base, "public.example", privateIp, 1000);
        } catch (IllegalArgumentException expected) {
            ctorRejected = true;
        }
        assertTrue(ctorRejected, "Constructor rejects non-public pinned address");

        PinnedHttpsClient.PinnedSslSocketFactory factory =
            new PinnedHttpsClient.PinnedSslSocketFactory(base, "public.example", publicIp, 1000);

        // Zero-arg createSocket() fails closed
        boolean zeroArgRejected = false;
        try {
            factory.createSocket();
        } catch (IOException expected) {
            zeroArgRejected = true;
        }
        assertTrue(zeroArgRejected, "Zero-arg createSocket() must fail closed");

        // Unconnected socket passed to createSocket(Socket, host, port, autoClose) fails closed
        boolean unconnectedRejected = false;
        try (Socket unconnected = new Socket()) {
            factory.createSocket(unconnected, "public.example", 443, false);
        } catch (IOException expected) {
            unconnectedRejected = true;
        }
        assertTrue(unconnectedRejected, "Unconnected layered socket must fail closed");

        // REAL connected socket to 127.0.0.1 masquerading with expectedHost MUST be rejected!
        try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            ExecutorService acceptPool = Executors.newSingleThreadExecutor();
            acceptPool.submit(() -> {
                while (!server.isClosed()) {
                    try (Socket accepted = server.accept()) {
                        // Accept and close deterministically so queued loopback probes never time out.
                    } catch (IOException ignored) {
                        if (server.isClosed()) break;
                    }
                }
            });
            try {
                Socket client = new Socket();
                client.connect(new InetSocketAddress("127.0.0.1", server.getLocalPort()), 1000);
                boolean peerMismatchRejected = false;
                try {
                    factory.createSocket(client, "public.example", 443, true);
                } catch (IOException expected) {
                    peerMismatchRejected = true;
                }
                assertTrue(peerMismatchRejected, "Layered socket connected to wrong peer IP MUST be rejected");
                assertTrue(client.isClosed(), "Rejected autoClose=true socket closed cleanly");

                // Also verify Hls$PinnedHlsSocketFactory and McpClient$PinnedHostSocketFactory enforce peer IP!
                for (String clsName : Arrays.asList(
                        "in.devos.browser.Hls$PinnedHlsSocketFactory",
                        "in.devos.browser.agent.McpClient$PinnedHostSocketFactory")) {
                    Class<?> cls = Class.forName(clsName);
                    Constructor<?> ctor = cls.getDeclaredConstructor(SSLSocketFactory.class, String.class, InetAddress.class);
                    ctor.setAccessible(true);
                    SSLSocketFactory wrapped = (SSLSocketFactory) ctor.newInstance(base, "public.example", publicIp);
                    Socket c2 = new Socket();
                    c2.connect(new InetSocketAddress("127.0.0.1", server.getLocalPort()), 1000);
                    boolean subRejected = false;
                    try {
                        wrapped.createSocket(c2, "public.example", 443, true);
                    } catch (IOException expected) {
                        subRejected = true;
                    }
                    assertTrue(subRejected, clsName + " must reject wrong connected peer IP");
                    assertTrue(c2.isClosed(), clsName + " must close rejected autoClose=true socket");
                }
            } finally {
                server.close();
                acceptPool.shutdownNow();
            }
        }
    }

    // ---- 4. NavigationTracker ----

    private static void testNavigationTrackerScopingAndPartialRejection() {
        NavigationTracker tracker = new NavigationTracker();
        Set<String> scope = Collections.singleton("example.org");

        // Fast pre-wait completion (search registration BEFORE load!)
        long g1 = tracker.begin("tab-1", "https://duckduckgo.com/?q=test", "", false, null, "", true);
        tracker.onPageStarted("tab-1", "https://duckduckgo.com/?q=test");
        tracker.onProgress("tab-1", 100);
        tracker.onPageFinished("tab-1", "https://duckduckgo.com/?q=test");
        NavigationTracker.Outcome r1 = tracker.await(g1, 500, new AgentCancellationToken());
        assertEq(NavigationTracker.Status.SUCCESS, r1.status, "Fast pre-registered search succeeded");
        assertTrue(r1.toToolResult("Search").isOk(), "Success maps to ok");

        // Old finish callback race (Case A): reload same URL — old finish BEFORE onPageStarted ignored,
        // and even post-start finish WITHOUT fresh progress <100% is NOT trusted!
        long reloadUnverified = tracker.begin("tab-1", "https://example.org/a", "https://example.org/a", true, scope, "", true);
        tracker.onPageFinished("tab-1", "https://example.org/a"); // stale pre-start callback!
        tracker.onPageStarted("tab-1", "https://example.org/a");
        tracker.onPageFinished("tab-1", "https://example.org/a"); // no progress <100%!
        assertTrue(tracker.isActive(), "Same-URL reload without progress <100% stays unverified");
        assertEq(NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(reloadUnverified, 120, new AgentCancellationToken()).status,
            "Same-URL reload without progress <100% returns PARTIAL_UNVERIFIED");

        // Valid same-URL reload WITH fresh onPageStarted + onProgress(<100) + onPageFinished succeeds
        long reload = tracker.begin("tab-1", "https://example.org/a", "https://example.org/a", true, scope, "", true);
        tracker.onPageFinished("tab-1", "https://example.org/a"); // stale pre-start callback!
        tracker.onPageStarted("tab-1", "https://example.org/a");
        tracker.onProgress("tab-1", 40);
        tracker.onPageFinished("tab-1", "https://example.org/a");
        assertEq(NavigationTracker.Status.SUCCESS, tracker.await(reload, 500, new AgentCancellationToken()).status,
            "Reload succeeds on real post-start progress <100% + finish");

        // Old finish callback race (Case B): after new load started, stale prior finish ignored!
        long navNew = tracker.begin("tab-1", "https://example.org/new", "https://example.org/old", true, scope, "", true);
        tracker.onPageStarted("tab-1", "https://example.org/new");
        tracker.onPageFinished("tab-1", "https://example.org/old"); // stale! must be ignored!
        assertTrue(tracker.isActive(), "Stale prior-URL finish must NOT complete new request");
        tracker.onPageFinished("tab-1", "https://example.org/new");
        assertEq("https://example.org/new", tracker.await(navNew, 500, new AgentCancellationToken()).finalUrl,
            "Completed with NEW url, not stale OLD url");

        // One-time exactApprovedUrl allows exact approved destination (and strips tracking params), blocks other paths!
        long exactOk = tracker.begin("tab-1", "https://docs.other.org/guide", "", true, Collections.emptySet(),
            "https://docs.other.org/guide?utm_source=x", true);
        assertTrue(tracker.isRedirectAllowed("tab-1", "https://docs.other.org/guide"), "Exact approved URL allowed");
        assertTrue(!tracker.isRedirectAllowed("tab-1", "https://docs.other.org/secret"), "Different path on approved host BLOCKED");
        assertEq(NavigationTracker.Status.BLOCKED_SCOPE, tracker.await(exactOk, 500, new AgentCancellationToken()).status,
            "Redirect off one-time approved URL yields BLOCKED_SCOPE");

        // Empty restricted allowlist fails closed
        long emptyScope = tracker.begin("tab-1", "https://example.org/", "", true, Collections.emptySet(), "", true);
        assertTrue(!tracker.isRedirectAllowed("tab-1", "https://example.org/"), "Empty restricted scope blocks all");
        assertEq(NavigationTracker.Status.BLOCKED_SCOPE, tracker.await(emptyScope, 500, new AgentCancellationToken()).status,
            "Empty restricted scope -> BLOCKED_SCOPE");

        // Unrelated tab & stale callback ignored; same-document ignored while navigating
        long g2 = tracker.begin("tab-1", "https://example.org/a", "", true, scope, "", true);
        tracker.onPageStarted("tab-1", "https://example.org/a");
        tracker.onPageFinished("tab-99", "https://other.org/");
        tracker.onSameDocumentUpdate("tab-1", "https://example.org/a#frag");
        tracker.onProgress("tab-1", 80);
        NavigationTracker.Outcome partial = tracker.await(g2, 120, new AgentCancellationToken());
        assertEq(NavigationTracker.Status.PARTIAL_UNVERIFIED, partial.status, "Incomplete 80% is PARTIAL_UNVERIFIED");
        assertTrue(!partial.toToolResult("").isOk(), "Partial load must NEVER return success!");

        // Link Safety Gate pause state
        long gate = tracker.begin("tab-1", "https://risky.example/", "", false, null, "", true);
        tracker.pauseForSafetyGate(gate, "https://risky.example/", "Link gate review");
        assertEq(ToolResult.Status.PAUSED_FOR_USER,
            tracker.await(gate, 500, new AgentCancellationToken()).toToolResult("").status,
            "Safety gate maps to PAUSED_FOR_USER");

        // Unsafe HTTP redirect blocked
        long g4 = tracker.begin("tab-1", "https://example.org/redir", scope, true);
        assertTrue(!tracker.isRedirectAllowed("tab-1", "http://example.org/insecure"), "HTTP redirect rejected");
        assertEq(NavigationTracker.Status.BLOCKED_UNSAFE, tracker.await(g4, 500, new AgentCancellationToken()).status, "HTTP -> BLOCKED_UNSAFE");

        // In-scope redirect finishes as REDIRECTED_OK
        long g5 = tracker.begin("tab-1", "https://example.org/old", scope, true);
        assertTrue(tracker.isRedirectAllowed("tab-1", "https://docs.example.org/new"), "Subdomain redirect allowed");
        tracker.onPageFinished("tab-1", "https://docs.example.org/new");
        NavigationTracker.Outcome redirOk = tracker.await(g5, 500, new AgentCancellationToken());
        assertEq(NavigationTracker.Status.REDIRECTED_OK, redirOk.status, "In-scope redirect -> REDIRECTED_OK");
        assertTrue(redirOk.toToolResult("Docs").isOk(), "REDIRECTED_OK is ok");

        // Error followed by onPageFinished stays FAILED
        long g6 = tracker.begin("tab-1", "https://example.org/bad", scope, true);
        tracker.onError("tab-1", "https://example.org/bad", "ERR_NAME_NOT_RESOLVED");
        tracker.onPageFinished("tab-1", "https://example.org/bad");
        assertEq(NavigationTracker.Status.FAILED, tracker.await(g6, 500, new AgentCancellationToken()).status, "Error -> FAILED");

        // Stale generation cancelled immediately on new begin()
        long oldGen = tracker.begin("tab-1", "https://example.org/old", scope, true);
        long newGen = tracker.begin("tab-1", "https://example.org/new", scope, true);
        assertEq(NavigationTracker.Status.CANCELLED, tracker.await(oldGen, 100, new AgentCancellationToken()).status, "Superseded gen cancelled");
        tracker.onPageFinished("tab-1", "https://example.org/new");
        assertEq(NavigationTracker.Status.SUCCESS, tracker.await(newGen, 500, new AgentCancellationToken()).status, "New gen succeeds");

        // Prompt cancellation
        long g7 = tracker.begin("tab-1", "https://example.org/slow", scope, true);
        AgentCancellationToken tok = new AgentCancellationToken();
        ScheduledExecutorService ses = Executors.newSingleThreadScheduledExecutor();
        ses.schedule(tok::cancel, 40, TimeUnit.MILLISECONDS);
        long t0 = System.currentTimeMillis();
        NavigationTracker.Outcome cancelled = tracker.await(g7, 5000, tok);
        ses.shutdownNow();
        assertEq(NavigationTracker.Status.CANCELLED, cancelled.status, "Token cancels wait");
        assertTrue((System.currentTimeMillis() - t0) < 1000, "Cancel unblocks promptly");
    }

    // ---- 5. Workflow Approval, Crash Recovery & Side Effects ----

    private static void testWorkflowApprovalResumeAndSingleUse() {
        WorkflowEngine engine = new WorkflowEngine();
        WorkflowEngine.Workflow wf = new WorkflowEngine.Workflow(
            "wf.test", "Two Approval Workflow", WorkflowEngine.TriggerType.MANUAL, 60,
            Arrays.asList(
                new WorkflowEngine.Step("s1", WorkflowEngine.ActionType.CREATE_NOTE, "n1", false, 0),
                new WorkflowEngine.Step("s2", WorkflowEngine.ActionType.REQUEST_APPROVAL, "approve-first", true, 0),
                new WorkflowEngine.Step("s3", WorkflowEngine.ActionType.NOTIFY, "done-s3", false, 0),
                new WorkflowEngine.Step("s4", WorkflowEngine.ActionType.REQUEST_APPROVAL, "approve-second", true, 0)
            ), Collections.emptyMap(), 1);

        List<String> executed = new ArrayList<>();
        WorkflowEngine.StepExecutor exec = (step, vars) -> {
            executed.add(step.id);
            return "ok:" + step.id;
        };

        WorkflowEngine.RunResult paused = engine.run(wf, false, (s, t) -> false, exec);
        assertEq(WorkflowEngine.RunResult.Status.PENDING_APPROVAL, paused.status, "Pauses at s2");
        assertEq("s2", paused.pendingStepId, "Paused at exact step s2");
        assertEq(Collections.singletonList("s1"), executed, "Only s1 ran");

        long now = 1_000_000L;
        WorkflowEngine.Checkpoint cp = paused.toCheckpoint("run-1", wf, "https://example.org/p1", "obs-1", now, 60_000L);

        executed.clear();
        WorkflowEngine.RunResult rej = engine.resume(wf, cp, "https://example.org/p1", "obs-1", false, now + 1000, exec);
        assertEq(WorkflowEngine.RunResult.Status.REJECTED, rej.status, "Reject returns REJECTED");
        assertTrue(executed.isEmpty(), "Reject executes nothing");

        assertEq(WorkflowEngine.RunResult.Status.EXPIRED,
            engine.resume(wf, cp, "https://example.org/p1", "obs-1", true, now + 120_000L, exec).status,
            "Expired returns EXPIRED");
        assertEq(WorkflowEngine.RunResult.Status.STALE,
            engine.resume(wf, cp, "https://example.org/other", "obs-1", true, now + 1000, exec).status,
            "Changed page -> STALE");
        assertEq(WorkflowEngine.RunResult.Status.STALE,
            engine.resume(wf, cp, "https://example.org/p1", "obs-2", true, now + 1000, exec).status,
            "Changed obs -> STALE");

        WorkflowEngine.Checkpoint consumed = new WorkflowEngine.Checkpoint(
            "run-1", wf.id, 1, "s2", "REQUEST_APPROVAL", "approve-first",
            "https://example.org/p1", "obs-1", cp.savedVars, now, now + 60_000L, "completed");
        assertEq(WorkflowEngine.RunResult.Status.STALE,
            engine.resume(wf, consumed, "https://example.org/p1", "obs-1", true, now + 1000, exec).status,
            "Consumed approval cannot be reused");

        executed.clear();
        WorkflowEngine.RunResult resumed = engine.resume(wf, cp, "https://example.org/p1", "obs-1", true, now + 1000, exec);
        assertEq(WorkflowEngine.RunResult.Status.PENDING_APPROVAL, resumed.status, "Single-use approval stops at s4");
        assertEq("s4", resumed.pendingStepId, "Paused at s4");
        assertEq(Arrays.asList("s2", "s3"), executed, "s1 NOT re-run; only s2 and s3 ran");
    }

    private static void testWorkflowCrashRecoveryAndAmbiguousSideEffects() {
        WorkflowEngine.ApprovalRecovery before =
            WorkflowEngine.ApprovalRecovery.classifyInterrupted(WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "");
        assertEq("interrupted", before.nextStatus, "Died before execution -> interrupted");
        assertTrue(before.note.contains("no action ran"), "Clearly says no action ran");

        WorkflowEngine.ApprovalRecovery during =
            WorkflowEngine.ApprovalRecovery.classifyInterrupted(WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "s3 NOTIFY");
        assertEq("outcome_unknown", during.nextStatus, "Died during execution -> outcome_unknown");
        assertTrue(during.note.toLowerCase(Locale.ROOT).contains("outcome unknown"), "Explicit unknown outcome notice");
        assertTrue(during.note.toLowerCase(Locale.ROOT).contains("do not auto-retry"), "Explicit no-retry warning");

        WorkflowEngine.ApprovalRecovery mid =
            WorkflowEngine.ApprovalRecovery.classifyInterrupted(WorkflowEngine.ApprovalRecovery.PHASE_STEP_COMPLETED, "s2 done");
        assertEq("outcome_unknown", mid.nextStatus, "Died between steps -> outcome_unknown");

        WorkflowEngine.ApprovalRecovery after =
            WorkflowEngine.ApprovalRecovery.classifyInterrupted(WorkflowEngine.ApprovalRecovery.PHASE_ALL_STEPS_COMPLETED, "");
        assertEq("completed", after.nextStatus, "Died after all steps -> completed");

        // Side-effect step throwing ambiguous exception MUST NOT auto-retry (even with maxRetries=3!)
        WorkflowEngine engine = new WorkflowEngine();
        WorkflowEngine.Workflow sideWf = new WorkflowEngine.Workflow(
            "wf.side", "Side Effect", WorkflowEngine.TriggerType.MANUAL, 60,
            Collections.singletonList(new WorkflowEngine.Step("s1", WorkflowEngine.ActionType.CREATE_NOTE, "note", true, 3)),
            Collections.emptyMap(), 1);
        AtomicInteger attempts = new AtomicInteger(0);
        List<String> phases = new ArrayList<>();
        WorkflowEngine.Checkpoint cp = new WorkflowEngine.Checkpoint(
            "r1", sideWf.id, 0, "s1", "CREATE_NOTE", "note", "", "", Collections.emptyMap(), 100L, 100_000L, "pending");
        WorkflowEngine.RunResult ambig = engine.resume(
            sideWf, cp, "", "", true, 200L,
            (s, v) -> {
                attempts.incrementAndGet();
                throw new IOException("disk write timeout");
            },
            (phase, stepId, detail) -> phases.add(phase));
        assertEq(1, attempts.get(), "Ambiguous side-effect failure must NOT retry");
        assertEq(WorkflowEngine.RunResult.Status.OUTCOME_UNKNOWN, ambig.status, "Maps to OUTCOME_UNKNOWN");
        assertEq(Collections.singletonList(WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING), phases, "Phase recorded before step");

        // Deterministic SecurityException returns FAILED without retry
        WorkflowEngine.RunResult rejected = engine.resume(
            sideWf, cp, "", "", true, 200L,
            (s, v) -> { throw new SecurityException("Zero History active"); },
            null);
        assertEq(WorkflowEngine.RunResult.Status.FAILED, rejected.status, "Deterministic policy error -> FAILED");
    }

    private static void testWorkflowPhasePersistenceFailClosed() {
        WorkflowEngine engine = new WorkflowEngine();
        WorkflowEngine.Workflow twoStep = new WorkflowEngine.Workflow(
            "wf.phase", "Phase Fail Closed", WorkflowEngine.TriggerType.MANUAL, 60,
            Arrays.asList(
                new WorkflowEngine.Step("s1", WorkflowEngine.ActionType.CREATE_NOTE, "first", true, 0),
                new WorkflowEngine.Step("s2", WorkflowEngine.ActionType.NOTIFY, "second", false, 0)
            ), Collections.emptyMap(), 1);
        WorkflowEngine.Checkpoint cp = new WorkflowEngine.Checkpoint(
            "r-phase", twoStep.id, 0, "s1", "CREATE_NOTE", "first", "", "", Collections.emptyMap(), 100L, 100_000L, "pending");

        // 1. PHASE_EXECUTING returns false on first step -> stops BEFORE side effect
        AtomicInteger runs1 = new AtomicInteger(0);
        WorkflowEngine.RunResult failExecFalse = engine.resume(
            twoStep, cp, "", "", true, 200L,
            (s, v) -> { runs1.incrementAndGet(); return "ran"; },
            (phase, stepId, detail) -> false);
        assertEq(0, runs1.get(), "Step must NOT run when PHASE_EXECUTING returns false");
        assertEq(WorkflowEngine.RunResult.Status.FAILED, failExecFalse.status, "Pre-action persistence failure -> FAILED");
        assertTrue(failExecFalse.message.contains("no action ran"), "Truthfully states no action ran");

        // 2. PHASE_EXECUTING throws -> stops BEFORE side effect
        AtomicInteger runs2 = new AtomicInteger(0);
        WorkflowEngine.RunResult failExecThrow = engine.resume(
            twoStep, cp, "", "", true, 200L,
            (s, v) -> { runs2.incrementAndGet(); return "ran"; },
            (phase, stepId, detail) -> { throw new RuntimeException("sqlite read-only"); });
        assertEq(0, runs2.get(), "Step must NOT run when PHASE_EXECUTING throws");
        assertEq(WorkflowEngine.RunResult.Status.FAILED, failExecThrow.status, "Thrown phase write -> FAILED");

        // 3. PHASE_STEP_COMPLETED returns false -> side effect ran ONCE, NOT retried, OUTCOME_UNKNOWN
        AtomicInteger runs3 = new AtomicInteger(0);
        WorkflowEngine.RunResult failStepDone = engine.resume(
            twoStep, cp, "", "", true, 200L,
            (s, v) -> { runs3.incrementAndGet(); return "ran"; },
            (phase, stepId, detail) -> WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING.equals(phase));
        assertEq(1, runs3.get(), "Step ran once and was NOT retried");
        assertEq(WorkflowEngine.RunResult.Status.OUTCOME_UNKNOWN, failStepDone.status, "Failed completion phase -> OUTCOME_UNKNOWN");
        assertTrue(failStepDone.message.toLowerCase(Locale.ROOT).contains("outcome unknown"), "Explicit outcome unknown notice");

        // 4. PHASE_EXECUTING fails on second step -> s1 ran, s2 did NOT run, returns OUTCOME_UNKNOWN
        List<String> ranSteps = new ArrayList<>();
        WorkflowEngine.RunResult failSecond = engine.resume(
            twoStep, cp, "", "", true, 200L,
            (s, v) -> { ranSteps.add(s.id); return "ok"; },
            (phase, stepId, detail) -> !("s2".equals(stepId) && WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING.equals(phase)));
        assertEq(Collections.singletonList("s1"), ranSteps, "Only s1 ran before s2 phase write failed");
        assertEq(WorkflowEngine.RunResult.Status.OUTCOME_UNKNOWN, failSecond.status, "Partial sequence -> OUTCOME_UNKNOWN");

        // 5. PHASE_ALL_STEPS_COMPLETED fails -> returns OUTCOME_UNKNOWN
        WorkflowEngine.RunResult failAllDone = engine.resume(
            twoStep, cp, "", "", true, 200L,
            (s, v) -> "ok",
            (phase, stepId, detail) -> !WorkflowEngine.ApprovalRecovery.PHASE_ALL_STEPS_COMPLETED.equals(phase));
        assertEq(WorkflowEngine.RunResult.Status.OUTCOME_UNKNOWN, failAllDone.status, "Failed final phase -> OUTCOME_UNKNOWN");
    }

    private static void testWorkflowClaimRecoveryRaceAndStaleToken() throws Exception {
        WorkflowEngine.ApprovalCoordinator coord = new WorkflowEngine.ApprovalCoordinator();
        ConcurrentHashMap<String, WorkflowEngine.ApprovalRow> rows = new ConcurrentHashMap<>();
        rows.put("a1", new WorkflowEngine.ApprovalRow("a1", "pending", WorkflowEngine.ApprovalRecovery.PHASE_IDLE, "", ""));

        CountDownLatch insideClaimAfterDbWrite = new CountDownLatch(1);
        CountDownLatch allowClaimReturn = new CountDownLatch(1);
        AtomicBoolean pauseClaim = new AtomicBoolean(true);

        WorkflowEngine.ApprovalStore store = new WorkflowEngine.ApprovalStore() {
            @Override public synchronized boolean claimPending(String id, String nextStatus, String phase, String token, long nowMs) {
                WorkflowEngine.ApprovalRow cur = rows.get(id);
                if (cur == null || !"pending".equals(cur.status)) return false;
                rows.put(id, new WorkflowEngine.ApprovalRow(id, nextStatus, phase, token, ""));
                if (pauseClaim.compareAndSet(true, false)) {
                    insideClaimAfterDbWrite.countDown();
                    try { allowClaimReturn.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                }
                return true;
            }
            @Override public synchronized boolean updatePhase(String id, String token, String phase, String note, long nowMs) {
                WorkflowEngine.ApprovalRow cur = rows.get(id);
                if (cur == null || !"running".equals(cur.status) || !Objects.equals(cur.attemptToken, token)) return false;
                rows.put(id, new WorkflowEngine.ApprovalRow(id, cur.status, phase, cur.attemptToken, note));
                return true;
            }
            @Override public synchronized boolean finalizeAttempt(String id, String token, String nextStatus, String note, long nowMs) {
                WorkflowEngine.ApprovalRow cur = rows.get(id);
                if (cur == null || !"running".equals(cur.status) || !Objects.equals(cur.attemptToken, token)) return false;
                rows.put(id, new WorkflowEngine.ApprovalRow(id, nextStatus, WorkflowEngine.ApprovalRecovery.PHASE_FINALIZED, cur.attemptToken, note));
                return true;
            }
            @Override public synchronized boolean recoverRunning(String id, String expectedToken, String nextStatus, String nextPhase, String note, long nowMs) {
                WorkflowEngine.ApprovalRow cur = rows.get(id);
                if (cur == null || !"running".equals(cur.status) || !Objects.equals(cur.attemptToken, expectedToken)) return false;
                rows.put(id, new WorkflowEngine.ApprovalRow(id, nextStatus, nextPhase, cur.attemptToken, note));
                return true;
            }
            @Override public synchronized List<WorkflowEngine.ApprovalRow> listRunning() {
                List<WorkflowEngine.ApprovalRow> out = new ArrayList<>();
                for (WorkflowEngine.ApprovalRow r : rows.values()) {
                    if ("running".equals(r.status)) out.add(r);
                }
                return out;
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            // Thread A claims a1 and pauses right AFTER the DB row becomes 'running'
            Future<Boolean> claimA = pool.submit(() ->
                coord.registerAndClaim(store, "a1", "running", WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "tok-live", 10L));
            assertTrue(insideClaimAfterDbWrite.await(3, TimeUnit.SECONDS), "Claim A paused after DB write");

            // Thread B runs recovery scan while Claim A has NOT yet returned — MUST skip live attempt!
            int recoveredWhileLive = coord.recoverInterrupted(store, 20L, null);
            assertEq(0, recoveredWhileLive, "Recovery must NOT classify live in-flight claim as interrupted");
            assertEq("running", rows.get("a1").status, "Live row remains running");

            // Thread C tries duplicate claim on a1 — MUST fail and NOT remain registered
            boolean dupClaim = coord.registerAndClaim(store, "a1", "running", WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "tok-dup", 25L);
            assertTrue(!dupClaim, "Duplicate approval claim must fail");
            assertTrue(!coord.isAttemptActive("tok-dup"), "Failed duplicate claim token must be unregistered");

            allowClaimReturn.countDown();
            assertTrue(claimA.get(3, TimeUnit.SECONDS), "Claim A succeeded");

            // Wrong/stale attempt token CANNOT update phase or finalize
            assertTrue(!store.updatePhase("a1", "tok-stale", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "bad", 30L),
                "Stale token cannot update phase");
            assertTrue(!store.finalizeAttempt("a1", "tok-stale", "completed", "bad", 30L),
                "Stale token cannot finalize live attempt");

            // Active attempt updates phase and finalizes cleanly
            assertTrue(store.updatePhase("a1", "tok-live", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "s1", 31L),
                "Matching live token updates phase");
            assertTrue(store.finalizeAttempt("a1", "tok-live", "completed", "done", 32L),
                "Matching live token finalizes");
            coord.unregisterAttempt("tok-live");

            // Stale recovery after finalization or token change returns false
            assertTrue(!store.recoverRunning("a1", "tok-live", "interrupted", WorkflowEngine.ApprovalRecovery.PHASE_FINALIZED, "stale", 40L),
                "Recovery cannot overwrite finalized row");
            rows.put("a2", new WorkflowEngine.ApprovalRow("a2", "running", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "tok-new", ""));
            assertTrue(!store.recoverRunning("a2", "tok-old", "interrupted", WorkflowEngine.ApprovalRecovery.PHASE_FINALIZED, "stale", 40L),
                "Recovery with stale token cannot overwrite newer attempt");
            assertEq(1, coord.recoverInterrupted(store, 41L, null), "Orphaned executing row recovered once");
            assertEq("outcome_unknown", rows.get("a2").status, "Orphaned executing row -> outcome_unknown");
        } finally {
            pool.shutdownNow();
        }
    }

    private static void testPageWatchPublishAndPrivacyRaces() {
        PageWatchStore.WatchCoordinator coord = new PageWatchStore.WatchCoordinator();
        AtomicReference<List<PageWatchStore.Watch>> db = new AtomicReference<>(new ArrayList<>());
        AtomicBoolean bgAllowed = new AtomicBoolean(true);
        AtomicInteger published = new AtomicInteger(0);
        PageWatchStore.BackingStore store = new PageWatchStore.BackingStore() {
            @Override public List<PageWatchStore.Watch> load() { return new ArrayList<>(db.get()); }
            @Override public void save(List<PageWatchStore.Watch> watches) { db.set(new ArrayList<>(watches)); }
        };
        PageWatchStore.PrivacyPolicy policy = bgAllowed::get;
        PageWatchStore.SchedulerPort scheduler = new PageWatchStore.SchedulerPort() {
            @Override public PageWatchStore.ScheduleState schedule(PageWatchStore.Watch watch) {
                return PageWatchStore.ScheduleState.ACTIVE;
            }
            @Override public void cancelSlot(int jobSlot) {}
        };
        String day = "2026-12-28";

        PageWatchStore.Watch w = coord.addWatch(store, new PageWatchStore.Watch(
            "wp1", 1, "Docs", "https://example.org/docs", 60, true, true,
            PageWatchStore.ScheduleState.DISABLED, "Old", 10L, day, 0, ""), policy, scheduler);
        PageWatchStore.CheckSnapshot snap = coord.beginCheck(store, w.id, day, policy, scheduler);

        // Consent withdrawn while check is in flight -> commitAndPublish MUST NOT save or notify
        coord.setWatchConsent(store, w.id, false, policy, scheduler);
        PageWatchStore.CommitResult afterConsent = coord.commitAndPublish(
            store, snap, PageWatchStore.CheckOutcome.UNCHANGED, "New", "HTTP 200", day, 20L, policy,
            ev -> published.incrementAndGet());
        assertTrue(!afterConsent.applied && afterConsent.abortReason == PageWatchStore.AbortReason.NO_CONSENT,
            "Consent withdrawal blocks commitAndPublish");
        assertEq(0, published.get(), "No notification emitted after consent withdrawal");

        // Re-grant consent -> old snapshot rejected as STALE_GENERATION, no notification
        coord.setWatchConsent(store, w.id, true, policy, scheduler);
        PageWatchStore.CommitResult staleAfterRegrant = coord.commitAndPublish(
            store, snap, PageWatchStore.CheckOutcome.UNCHANGED, "Stale", "HTTP 200", day, 25L, policy,
            ev -> published.incrementAndGet());
        assertTrue(!staleAfterRegrant.applied && staleAfterRegrant.abortReason == PageWatchStore.AbortReason.STALE_GENERATION,
            "Stale generation rejected after consent toggle");
        assertEq(0, published.get(), "No notification emitted for stale generation");

        // Zero History flipped ON via applyPrivacyToggle blocks in-flight commitAndPublish & runIfBackgroundAllowed
        PageWatchStore.CheckSnapshot snap2 = coord.beginCheck(store, w.id, day, policy, scheduler);
        coord.applyPrivacyToggle(store, scheduler, () -> bgAllowed.set(false), true);
        PageWatchStore.CommitResult afterZh = coord.commitAndPublish(
            store, snap2, PageWatchStore.CheckOutcome.UNCHANGED, "New", "HTTP 200", day, 30L, policy,
            ev -> published.incrementAndGet());
        assertTrue(!afterZh.applied && afterZh.abortReason == PageWatchStore.AbortReason.ZERO_HISTORY,
            "Zero History blocks commitAndPublish");
        assertTrue(!coord.runIfBackgroundAllowed(policy, published::incrementAndGet),
            "runIfBackgroundAllowed blocks cron publish under Zero History");
        assertTrue(!coord.publishWatchNoticeIfCurrent(store, w.id, snap2.generation, policy, published::incrementAndGet),
            "publishWatchNoticeIfCurrent blocks under Zero History");
        assertEq(0, published.get(), "No inbox/notification emitted under Zero History");
    }

    private static void testNavigationTrackerRedirectOrderingAndDispatchGate() {
        NavigationTracker tracker = new NavigationTracker();
        Set<String> scope = Collections.singleton("example.org");

        // 1. Pre-dispatch stale callbacks ignored until markDispatchInitiated()
        long gDisp = tracker.begin("tab-1", "https://example.org/new", "https://example.org/old", true, scope, "", true);
        tracker.awaitDispatch(gDisp);
        tracker.onPageStarted("tab-1", "https://example.org/old");
        tracker.onPageFinished("tab-1", "https://example.org/old");
        tracker.onError("tab-1", "https://example.org/old", "ERR_ABORTED");
        assertTrue(tracker.isActive(), "Pre-dispatch stale callbacks must be ignored");
        tracker.markDispatchInitiated(gDisp);
        tracker.onPageStarted("tab-1", "https://example.org/new");
        tracker.onPageFinished("tab-1", "https://example.org/new");
        assertEq(NavigationTracker.Status.SUCCESS, tracker.await(gDisp, 500, new AgentCancellationToken()).status,
            "Post-dispatch real load succeeds");

        // 2. Redirect ordering: finish/error for ORIGINAL URL after redirect started MUST be ignored!
        long gRedir = tracker.begin("tab-1", "https://example.org/start", "", true, scope, "", true);
        tracker.onPageStarted("tab-1", "https://example.org/start");
        assertTrue(tracker.isRedirectAllowed("tab-1", "https://example.org/final"), "Redirect allowed");
        tracker.onPageFinished("tab-1", "https://example.org/start"); // stale original-URL finish!
        tracker.onError("tab-1", "https://example.org/start", "ERR_CANCELLED"); // stale original-URL error!
        assertTrue(tracker.isActive(), "Stale original-URL finish/error after redirect must NOT complete request");
        tracker.onPageStarted("tab-1", "https://example.org/final");
        tracker.onPageFinished("tab-1", "https://example.org/final");
        NavigationTracker.Outcome redirOut = tracker.await(gRedir, 500, new AgentCancellationToken());
        assertEq(NavigationTracker.Status.REDIRECTED_OK, redirOut.status, "Completes on final redirect target");
        assertEq("https://example.org/final", redirOut.finalUrl, "Final URL is redirect target, not original URL");

        // 3. Tracking-param normalization via onUrlNormalized updates expected target
        long gNorm = tracker.begin("tab-1", "https://example.org/page?utm_source=x", "", true, scope, "", true);
        tracker.onUrlNormalized("tab-1", "https://example.org/page?utm_source=x", "https://example.org/page");
        tracker.onPageFinished("tab-1", "https://example.org/page?utm_source=x"); // stale pre-clean URL!
        assertTrue(tracker.isActive(), "Pre-normalized URL finish ignored");
        tracker.onPageFinished("tab-1", "https://example.org/page");
        assertEq("https://example.org/page", tracker.await(gNorm, 500, new AgentCancellationToken()).finalUrl,
            "Normalized URL completes request");

        // 4. Same-URL reload without fresh finish times out as PARTIAL_UNVERIFIED / TIMED_OUT (never SUCCESS)
        long gReload = tracker.begin("tab-1", "https://example.org/same", "https://example.org/same", true, scope, "", true);
        tracker.onPageFinished("tab-1", "https://example.org/same"); // stale pre-start!
        tracker.onSameDocumentUpdate("tab-1", "https://example.org/same"); // same-doc must not complete reload!
        NavigationTracker.Outcome reloadTimeout = tracker.await(gReload, 120, new AgentCancellationToken());
        assertEq(NavigationTracker.Status.TIMED_OUT, reloadTimeout.status, "Unstarted same-URL reload times out truthfully");

        // 5. Same-URL reload while prior load may still be in flight -> PARTIAL_UNVERIFIED (never SUCCESS)
        long gAmbig = tracker.begin("tab-1", "https://example.org/same", "https://example.org/same",
            true, scope, "", true, true);
        tracker.onPageStarted("tab-1", "https://example.org/same");
        tracker.onProgress("tab-1", 50);
        tracker.onProgress("tab-1", 100);
        tracker.onPageFinished("tab-1", "https://example.org/same");
        NavigationTracker.Outcome ambigOut = tracker.await(gAmbig, 500, new AgentCancellationToken());
        assertEq(NavigationTracker.Status.PARTIAL_UNVERIFIED, ambigOut.status,
            "Ambiguous in-flight same-URL reload returns PARTIAL_UNVERIFIED");
        assertTrue(ambigOut.ambiguous, "Outcome.ambiguous flag must be true");
        assertTrue(!ambigOut.toToolResult("").retryable, "PARTIAL_UNVERIFIED must NOT auto-retry");
        assertEq(NavigationTracker.AMBIGUOUS_SAME_URL_DETAIL, ambigOut.detail,
            "Ambiguous reload exposes explicit ownership detail");

        // Subresource SSL error ignored; matching main-frame SSL error fails immediately
        long gSsl = tracker.begin("tab-1", "https://example.org/secure", "", true, scope, "", true);
        tracker.onMainFrameSslError("tab-1", "https://cdn.other.org/img.png", "SSL error");
        assertTrue(tracker.isActive(), "Non-matching subresource SSL error must not abort main-frame load");
        tracker.onMainFrameSslError("tab-1", "https://example.org/secure", "SSL error");
        assertEq(NavigationTracker.Status.FAILED, tracker.await(gSsl, 500, new AgentCancellationToken()).status,
            "Matching main-frame SSL error fails immediately");

        // 6. markPriorLoadInFlight pre-commit URL collision vs different in-flight URL
        long gPreCommit = tracker.begin("tab-1", "https://example.org/target", "https://example.org/old",
            true, scope, "", true);
        tracker.markPriorLoadInFlight(gPreCommit, "https://example.org/target");
        tracker.onPageStarted("tab-1", "https://example.org/target");
        tracker.onProgress("tab-1", 40);
        tracker.onPageFinished("tab-1", "https://example.org/target");
        assertEq(NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(gPreCommit, 500, new AgentCancellationToken()).status,
            "Pre-commit same-URL collision returns PARTIAL_UNVERIFIED");

        // 7. onProgress regression / negative values / repeated onPageStarted on same-URL reload
        long gRegress = tracker.begin("tab-1", "https://example.org/same", "https://example.org/same",
            true, scope, "", true);
        tracker.onProgress("tab-1", 40); // pre-start progress ignored
        tracker.onPageStarted("tab-1", "https://example.org/same");
        tracker.onProgress("tab-1", -1); // negative ignored
        tracker.onProgress("tab-1", 70);
        tracker.onProgress("tab-1", 30); // regression marks ownership ambiguous!
        tracker.onPageFinished("tab-1", "https://example.org/same");
        assertEq(NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(gRegress, 500, new AgentCancellationToken()).status,
            "Progress regression on same-URL reload returns PARTIAL_UNVERIFIED");

        // 8. onUrlNormalized returns false on unsafe / out-of-scope normalized URL
        long gNormBad = tracker.begin("tab-1", "https://example.org/a", "", true, scope, "", true);
        assertTrue(!tracker.onUrlNormalized("tab-1", "https://example.org/a", "http://example.org/a"),
            "Downgraded normalized URL rejected with false");
        assertEq(NavigationTracker.Status.BLOCKED_UNSAFE,
            tracker.await(gNormBad, 500, new AgentCancellationToken()).status,
            "Downgraded normalized URL yields BLOCKED_UNSAFE");

        // 9. Multi-hop redirect A -> B -> C ignores stale error from intermediate hop B
        long gMulti = tracker.begin("tab-1", "https://example.org/a", "", true, scope, "", true);
        tracker.onPageStarted("tab-1", "https://example.org/a");
        assertTrue(tracker.isRedirectAllowed("tab-1", "https://example.org/b"), "Hop B allowed");
        assertTrue(tracker.isRedirectAllowed("tab-1", "https://example.org/c"), "Hop C allowed");
        tracker.onError("tab-1", "https://example.org/b", "ERR_ABORTED");
        assertTrue(tracker.isActive(), "Stale error for intermediate hop B ignored");
        tracker.onPageStarted("tab-1", "https://example.org/c");
        tracker.onPageFinished("tab-1", "https://example.org/c");
        assertEq("https://example.org/c",
            tracker.await(gMulti, 500, new AgentCancellationToken()).finalUrl,
            "Multi-hop redirect completes at final target C");

        // 10. Safety/scope check takes precedence over ownershipAmbiguous
        long gSafe = tracker.begin("tab-1", "https://example.org/same", "https://example.org/same",
            true, scope, "", true, true);
        tracker.onPageStarted("tab-1", "http://example.org/downgraded");
        assertEq(NavigationTracker.Status.BLOCKED_UNSAFE,
            tracker.await(gSafe, 500, new AgentCancellationToken()).status,
            "Unsafe downgrade still yields BLOCKED_UNSAFE despite ambiguity");

        // 11. goBack-style empty expectedUrl landing on in-flight URL -> PARTIAL_UNVERIFIED
        long gBack = tracker.begin("tab-1", "", "https://example.org/old", true, scope, "", true);
        tracker.markPriorLoadInFlight(gBack, "https://example.org/back");
        tracker.onPageStarted("tab-1", "https://example.org/back");
        tracker.onProgress("tab-1", 50);
        tracker.onPageFinished("tab-1", "https://example.org/back");
        assertEq(NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(gBack, 500, new AgentCancellationToken()).status,
            "goBack landing on prior in-flight URL returns PARTIAL_UNVERIFIED");
    }

    private static void testBotMemoryPrivacyConcurrencyAndNoLostUpdates() {
        BotMemoryStore.MemoryCoordinator coord = new BotMemoryStore.MemoryCoordinator();
        AtomicReference<List<BotMemoryStore.Note>> notesDb = new AtomicReference<>(new ArrayList<>());
        AtomicReference<List<BotMemoryStore.Mission>> missionsDb = new AtomicReference<>(new ArrayList<>());
        AtomicBoolean historyAllowed = new AtomicBoolean(true);

        BotMemoryStore.MemoryCoordinator.NoteBackend noteBackend = new BotMemoryStore.MemoryCoordinator.NoteBackend() {
            @Override public List<BotMemoryStore.Note> loadNotes() { return new ArrayList<>(notesDb.get()); }
            @Override public void saveNotes(List<BotMemoryStore.Note> notes) { notesDb.set(new ArrayList<>(notes)); }
        };
        BotMemoryStore.MemoryCoordinator.MissionBackend missionBackend = new BotMemoryStore.MemoryCoordinator.MissionBackend() {
            @Override public List<BotMemoryStore.Mission> loadMissions() { return new ArrayList<>(missionsDb.get()); }
            @Override public void saveMissions(List<BotMemoryStore.Mission> missions) { missionsDb.set(new ArrayList<>(missions)); }
        };
        BotMemoryStore.MemoryCoordinator.PrivacyCheck privacy = historyAllowed::get;

        BotMemoryStore.Note n1 = coord.addNote(noteBackend, privacy, "research", "first note", 10L);
        BotMemoryStore.Note n2 = coord.addNote(noteBackend, privacy, "study", "second note", 11L);
        assertTrue(n1 != null && n2 != null && notesDb.get().size() == 2, "Both notes preserved without lost update");
        assertTrue(coord.recordMission(missionBackend, privacy,
            new BotMemoryStore.Mission("m1", "research", "Research", "goal", "completed", "", "ok", 12L)),
            "Mission recorded when history allowed");

        // Zero History toggled ON clears notes & missions and blocks subsequent writes
        coord.applyZeroHistoryToggle(
            () -> historyAllowed.set(false),
            () -> { notesDb.set(new ArrayList<>()); missionsDb.set(new ArrayList<>()); },
            true);
        assertTrue(coord.addNote(noteBackend, privacy, "research", "should not persist", 20L) == null,
            "Zero History blocks bot note writes");
        assertTrue(!coord.recordMission(missionBackend, privacy,
            new BotMemoryStore.Mission("m2", "research", "Research", "goal2", "completed", "", "ok", 21L)),
            "Zero History blocks mission writes");
        assertTrue(notesDb.get().isEmpty() && missionsDb.get().isEmpty(), "History remains empty under Zero History");
    }

    private static void testPermissionGatewayHardScopeAndHandoffChain() {
        ToolRegistry reg = new ToolRegistry();
        AgentStudio.Profile botA = new AgentStudio.Profile(
            "bota", "Bot A", "Docs A", "A", "read", 6, false, AgentMode.RESEARCH,
            Collections.singleton("docs.example.org"), true, "open_url", "read_page", "summarize_content");
        AgentStudio.Profile botB = new AgentStudio.Profile(
            "botb", "Bot B", "Docs B", "B", "summarize", 6, false, AgentMode.RESEARCH,
            Collections.singleton("sub.docs.example.org"), true, "read_page", "summarize_content", "export_report");
        AgentStudio.Profile botC = new AgentStudio.Profile(
            "botc", "Bot C", "Disjoint C", "C", "read", 6, false, AgentMode.RESEARCH,
            Collections.singleton("other.org"), true, "read_page");

        // A -> B narrows both tools and hard domains (cannot be widened by one-time approval!)
        AgentHandoff.CreationResult hop1 = AgentHandoff.createPacket(
            botA, botB, "summarize", "evidence", null, 0,
            Collections.singleton("example.org"),
            botA.allowedDomains,
            new LinkedHashSet<>(Arrays.asList("open_url", "read_page", "summarize_content")));
        assertTrue(hop1.isOk(), "Hop 1 succeeded");
        assertEq(1, hop1.packet.hopDepth, "Hop 1 depth");
        assertEq(Collections.singleton("sub.docs.example.org"), hop1.packet.hardAllowedDomainsOrNull(),
            "Hard domain narrowed to sub.docs.example.org");
        assertEq(new LinkedHashSet<>(Arrays.asList("read_page", "summarize_content")), hop1.packet.allowedTools,
            "Tools narrowed to intersection");

        // Gateway in ASK mode (denyOutOfScope=false) MUST STILL DENY outside hardAllowedDomains
        PermissionGateway askWithHardLock = new PermissionGateway(
            5, 10_000L, 2,
            Collections.singleton("example.org"),
            hop1.packet.hardAllowedDomainsOrNull(),
            hop1.packet.allowedTools,
            0, 2000, null, false);
        PermissionGateway.Decision outsideHard = askWithHardLock.evaluate(
            AgentMode.RESEARCH, reg.get("read_page"),
            AgentAction.call("read_page", Collections.emptyMap(), ""),
            0, 10L, 0, "https://docs.example.org/page");
        assertEq(PermissionGateway.Verdict.DENY, outsideHard.verdict,
            "One-time ASK approval MUST NOT bypass non-overridable bot/handoff hard domain scope");

        // B -> C with disjoint domains produces fail-closed hard domain set
        AgentHandoff.CreationResult hop2 = AgentHandoff.createPacket(
            botB, botC, "disjoint", "evidence", null, hop1.packet.hopDepth,
            hop1.packet.allowedDomainsOrNull(),
            hop1.packet.hardAllowedDomainsOrNull(),
            hop1.packet.allowedTools);
        assertTrue(hop2.isOk(), "Hop 2 packet created");
        assertEq(2, hop2.packet.hopDepth, "Hop 2 depth");
        assertTrue(hop2.packet.hardAllowedDomains.contains(AgentStudio.DISJOINT_DOMAIN_SENTINEL),
            "Disjoint bot domains fail closed across multi-hop chain");

        // Hop 3 blocked by MAX_HANDOFF_DEPTH
        assertTrue(!AgentHandoff.createPacket(
            botC, botA, "too deep", "ctx", null, hop2.packet.hopDepth,
            hop2.packet.allowedDomainsOrNull(), hop2.packet.hardAllowedDomainsOrNull(), hop2.packet.allowedTools).isOk(),
            "Hop 3 blocked by MAX_HANDOFF_DEPTH");

        // Explicitly empty tool allowlist fails closed (never means all tools!)
        PermissionGateway noToolsGw = new PermissionGateway(
            5, 10_000L, 2, null, null, Collections.emptySet(), 0, 2000, null, false);
        assertTrue(noToolsGw.isToolRestricted(), "Empty non-null tool set is restricted");
        assertEq(PermissionGateway.Verdict.DENY,
            noToolsGw.evaluate(AgentMode.RESEARCH, reg.get("read_page"),
                AgentAction.call("read_page", Collections.emptyMap(), ""), 0, 10L, 0, "https://example.org/").verdict,
            "Empty tool set denies read_page");
    }

    // ---- 6. PermissionGateway Domain Validation, Empty Restricted & One-Time Approval ----

    private static void testPermissionGatewayRealTaskScope() {
        ToolRegistry reg = new ToolRegistry();

        // Unrestricted (null) vs explicitly empty restricted allowlist (emptySet -> fail closed!)
        PermissionGateway unrestricted = new PermissionGateway(10, 60_000L, 2, null, null, 1, 4000, null, true);
        assertTrue(!unrestricted.isDomainRestricted(), "null domains = unrestricted");
        assertTrue(unrestricted.isHostInScope("example.org"), "Unrestricted allows public host");

        PermissionGateway emptyRestricted = new PermissionGateway(
            10, 60_000L, 2, Collections.emptySet(), null, 1, 4000, null, false);
        assertTrue(emptyRestricted.isDomainRestricted(), "empty non-null set = restricted");
        assertTrue(!emptyRestricted.isHostInScope("example.org"), "Empty restricted allowlist fails closed");
        assertTrue(emptyRestricted.describeScope().contains("NONE"), "Scope description shows NONE fail-closed");
        PermissionGateway.Decision emptyOpen = emptyRestricted.evaluate(
            AgentMode.RESEARCH, reg.get("open_url"),
            AgentAction.call("open_url", Collections.singletonMap("url", "https://example.org"), ""),
            0, 100L, 0, "");
        assertEq(PermissionGateway.Verdict.DENY, emptyOpen.verdict, "Empty restricted allowlist DENIES open_url even in ASK mode");

        // Domain validation & normalization (allow at most ONE trailing dot; reject multiple trailing dots)
        assertEq("example.org", PermissionGateway.normalizeAndValidateDomain("Example.ORG."), "Case + single trailing dot normalized");
        assertEq("sub.example.org", PermissionGateway.normalizeAndValidateDomain("https://SUB.example.org./"), "HTTPS prefix + single trailing dot/slash normalized");
        assertTrue(PermissionGateway.normalizeAndValidateDomain("example.org..") == null,
            "Multiple trailing dots rejected in bare domain");
        assertTrue(PermissionGateway.normalizeAndValidateDomain("https://SUB.example.org.../") == null,
            "Multiple trailing dots rejected in HTTPS domain");
        for (String bad : Arrays.asList(
                "", "http://example.org", "user@example.org", "*.example.org", "example.org/path",
                "example.org:8443", "foo..bar", "-bad.org", "bad-.org", "localhost", "127.0.0.1",
                "192.168.1.1", "0177.0.0.1", "999.1.1.1", "bad host.org", "com",
                "example.org..", "https://SUB.example.org.../")) {
            assertTrue(PermissionGateway.normalizeAndValidateDomain(bad) == null,
                "Malformed/unsafe domain rejected: " + bad);
        }

        // Consistent strict hostOf & isPublicHttpsUrl policy for trailing dots, malformed authority, userinfo, private hosts
        assertEq("example.org", PrivacyEngine.hostOf("https://Example.ORG./path"),
            "PrivacyEngine.hostOf normalizes valid single trailing dot");
        assertTrue(PrivacyEngine.isPublicHttpsUrl("https://Example.ORG./path"),
            "PrivacyEngine.isPublicHttpsUrl allows valid single trailing dot");
        assertEq("", PrivacyEngine.hostOf("https://Example.ORG../path"),
            "PrivacyEngine.hostOf rejects malformed multiple trailing dots");
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://Example.ORG../path"),
            "PrivacyEngine.isPublicHttpsUrl rejects malformed multiple trailing dots");
        assertEq("", PrivacyEngine.hostOf("https://SUB.example.org.../"),
            "PrivacyEngine.hostOf rejects triple trailing dots");
        assertTrue(!PrivacyEngine.isPublicHttpsUrl("https://SUB.example.org.../"),
            "PrivacyEngine.isPublicHttpsUrl rejects triple trailing dots");

        // Malformed authority & userinfo regression checks
        for (String malformed : Arrays.asList(
                "https://bad host.org/path",
                "https://exa_mple.org/path",
                "https://example.org:99999/path",
                "https://[unclosed/path",
                "https:///path",
                "https://user:pass@example.org/path",
                "https://example.org@evil.org/path")) {
            assertTrue(!PrivacyEngine.isPublicHttpsUrl(malformed),
                "Malformed/userinfo URL rejected by isPublicHttpsUrl: " + malformed);
        }
        assertEq("", PrivacyEngine.hostOf("https://bad host.org/path"), "Space in authority -> empty host");
        assertEq("", PrivacyEngine.hostOf("https://exa_mple.org/path"), "Underscore in authority -> empty host");
        assertEq("", PrivacyEngine.hostOf("https://[unclosed/path"), "Unclosed IPv6 literal -> empty host");
        assertEq("", PrivacyEngine.hostOf("https:///path"), "Empty authority -> empty host");

        // Private/local address regression checks
        for (String priv : Arrays.asList(
                "https://127.0.0.1/", "https://localhost/", "https://10.0.0.1/", "https://192.168.1.1/",
                "https://172.16.0.1/", "https://169.254.169.254/", "https://[::1]/",
                "https://2130706433/", "https://0x7f000001/", "https://127.1/", "https://0177.0.0.1/",
                "https://metadata.google.internal/", "https://127.0.0.1.nip.io/")) {
            assertTrue(!PrivacyEngine.isPublicHttpsUrl(priv),
                "Private/local address rejected: " + priv);
        }

        PermissionGateway denyGw = new PermissionGateway(
            10, 60_000L, 2, Collections.singleton("Example.ORG."), null, 1, 4000, null, true);
        assertTrue(denyGw.isHostInScope("example.org"), "Exact domain allowed");
        assertTrue(denyGw.isHostInScope("example.org."), "Single trailing dot allowed in scope");
        assertTrue(!denyGw.isHostInScope("example.org.."), "Multiple trailing dots rejected in scope");
        assertTrue(denyGw.isHostInScope("docs.example.org"), "Subdomain allowed");
        assertTrue(!denyGw.isHostInScope("evil-example.org"), "Prefix spoof rejected");
        assertTrue(!denyGw.isHostInScope("example.org.evil.com"), "Suffix spoof rejected");

        // Scope enforcement on open_url with valid single trailing dot vs malformed/userinfo URLs
        assertEq(PermissionGateway.Verdict.ALLOW,
            denyGw.evaluate(AgentMode.RESEARCH, reg.get("open_url"),
                AgentAction.call("open_url", Collections.singletonMap("url", "https://Example.ORG./path"), ""),
                0, 100L, 0, "").verdict,
            "Valid single trailing dot URL allowed in scope");
        for (String blockedUrl : Arrays.asList(
                "https://Example.ORG../path",
                "https://SUB.example.org.../",
                "https://user@example.org/path",
                "https://example.org@evil.org/path",
                "https://exa_mple.org/path",
                "https://127.0.0.1/admin")) {
            assertEq(PermissionGateway.Verdict.DENY,
                denyGw.evaluate(AgentMode.RESEARCH, reg.get("open_url"),
                    AgentAction.call("open_url", Collections.singletonMap("url", blockedUrl), ""),
                    0, 100L, 0, "").verdict,
                "Malformed/unsafe URL denied by gateway: " + blockedUrl);
        }

        // Redirect to malformed multiple-trailing-dot URL blocked by NavigationTracker
        NavigationTracker redirTracker = new NavigationTracker();
        long redirGen = redirTracker.begin("tab-1", "https://example.org/start", Collections.singleton("example.org"), true);
        assertTrue(!redirTracker.isRedirectAllowed("tab-1", "https://Example.ORG../path"),
            "Redirect to malformed multiple-trailing-dot URL rejected");
        assertEq(NavigationTracker.Status.BLOCKED_UNSAFE,
            redirTracker.await(redirGen, 500, new AgentCancellationToken()).status,
            "Malformed redirect yields BLOCKED_UNSAFE");

        for (String toolName : PermissionGateway.PAGE_SCOPED_TOOLS) {
            AgentTool tool = reg.get(toolName);
            Map<String, String> args = new LinkedHashMap<>();
            for (String p : tool.requiredParams) args.put(p, "1");
            if (toolName.equals("fill_form_field")) args.put("field", "name");
            PermissionGateway.Decision d = denyGw.evaluate(
                AgentMode.RESEARCH, tool, AgentAction.call(toolName, args, ""), 0, 100L, 0, "https://outsider.org/page");
            assertEq(PermissionGateway.Verdict.DENY, d.verdict, "Out-of-scope page must DENY " + toolName);
        }

        // High-risk action on out-of-scope page preserves BOTH notices in ASK mode
        PermissionGateway askGw = denyGw.withScope(Collections.singleton("example.org"), null, null, false);
        PermissionGateway.Decision clickOut = askGw.evaluate(
            AgentMode.RESEARCH, reg.get("click_element"),
            AgentAction.call("click_element", Collections.singletonMap("id", "1"), ""),
            0, 100L, 0, "https://outsider.org/");
        assertEq(PermissionGateway.Verdict.REQUIRE_APPROVAL, clickOut.verdict, "ASK mode prompts on out-of-scope high-risk");
        assertTrue(clickOut.outOfScope && clickOut.reason.contains("high-risk"), "Combined out-of-scope + high-risk reason");

        // Tool allowlist enforces denied categories
        PermissionGateway readOnlyGw = denyGw.withScope(
            Collections.singleton("example.org"), Collections.singleton("read_page"), null, true);
        PermissionGateway.Decision clickBlocked = readOnlyGw.evaluate(
            AgentMode.RESEARCH, reg.get("click_element"),
            AgentAction.call("click_element", Collections.singletonMap("id", "1"), ""),
            0, 100L, 0, "https://example.org/");
        assertEq(PermissionGateway.Verdict.DENY, clickBlocked.verdict, "Excluded tool category denied");

        // Empty restricted handoff does NOT widen scope
        AgentStudio studio = new AgentStudio();
        AgentHandoff.CreationResult ho = AgentHandoff.createPacket(
            studio.get("research"), studio.get("study"), "read", "ctx", null, 0,
            Collections.emptySet(), Collections.singleton("read_page"));
        assertTrue(ho.isOk() && ho.packet.restrictDomains, "Handoff preserves restricted mode");
        assertTrue(ho.packet.allowedDomains.contains("scope-disjoint.invalid"), "Empty restricted handoff fails closed");
    }

    private static void testOneTimeOutOfScopeApprovalAndSearchScope() {
        ToolRegistry reg = new ToolRegistry();
        PermissionGateway askGw = new PermissionGateway(
            6, 30_000L, 2, Collections.singleton("example.org"), null, 0, 4000, null, false);

        List<ApprovalRequest> seenApprovals = new ArrayList<>();
        List<String> grantedDestUrls = new ArrayList<>();
        AtomicInteger step = new AtomicInteger(0);

        AgentController ctrl = AgentController.builder()
            .registry(reg)
            .gateway(askGw)
            .planner((g, m, r, mem) -> {
                int s = step.getAndIncrement();
                if (s == 0) return AgentAction.call("open_url", Collections.singletonMap("url", "https://docs.other.org/guide"), "first");
                if (s == 1) return AgentAction.call("open_url", Collections.singletonMap("url", "https://docs.other.org/other"), "second");
                return AgentAction.finish("done", "ok");
            })
            .executor(new AgentController.StructuredExecutor() {
                @Override public ToolResult execute(AgentAction action, AgentMemory memory, AgentCancellationToken token) {
                    return ToolResult.error("expected 4-arg execute", false);
                }
                @Override public ToolResult execute(AgentAction action, AgentMemory memory, AgentCancellationToken token, ApprovalRequest grant) {
                    assertTrue(grant != null && grant.outOfScopeApproval, "Executor received one-time out-of-scope grant");
                    grantedDestUrls.add(grant.destinationUrl);
                    return ToolResult.okUntrusted("Loaded " + grant.destinationUrl, grant.destinationUrl, "Guide", "", false);
                }
            })
            .approvalHandler((req, tok) -> {
                seenApprovals.add(req);
                // Approve ONLY the first exact destination, DENY the second!
                return "https://docs.other.org/guide".equals(req.destinationUrl);
            })
            .contextProvider(() -> new AgentController.PageContext("https://example.org/", ""))
            .build();

        ctrl.run("check guide then other", AgentMode.RESEARCH, new AgentCancellationToken());
        assertEq(2, seenApprovals.size(), "One-time approval MUST NOT expand scope for second out-of-scope URL");
        assertEq(Collections.singletonList("https://docs.other.org/guide"), grantedDestUrls,
            "Only the explicitly approved exact destination executed");
        assertEq(Collections.singleton("example.org"), askGw.allowedDomains(),
            "Persistent task scope stayed strictly example.org");

        // search_web resolves actual search engine host via ActionUrlResolver and denies out-of-scope search engine
        PermissionGateway denyGw = askGw.withScope(Collections.singleton("wikipedia.org"), null, null, true);
        AgentAuditLog audit = new AgentAuditLog(null);
        AtomicInteger sStep = new AtomicInteger(0);
        AgentController searchCtrl = AgentController.builder()
            .registry(reg)
            .gateway(denyGw)
            .audit(audit)
            .planner((g, m, r, mem) -> sStep.getAndIncrement() == 0
                ? AgentAction.call("search_web", Collections.singletonMap("query", "india"), "search")
                : AgentAction.finish("done", "ok"))
            .executor((a, mem, tok) -> ToolResult.ok("should not run"))
            .actionUrlResolver(a -> "search_web".equals(a.tool) ? "https://duckduckgo.com/?q=india" : "")
            .build();
        searchCtrl.run("search india", AgentMode.RESEARCH, new AgentCancellationToken());
        assertTrue(audit.entries().stream().anyMatch(e -> "search_web".equals(e.tool) && "DENY".equals(e.decision)),
            "search_web to out-of-scope duckduckgo.com DENIED when task scope is wikipedia.org");
    }

    // ---- 7. ZeroHistoryCoordinator Privacy Boundary & Stress Races ----

    private static void testZeroHistoryCoordinatorBoundaryRace() throws Exception {
        ZeroHistoryCoordinator coord = new ZeroHistoryCoordinator();
        AtomicBoolean historyAllowed = new AtomicBoolean(true);
        List<String> persisted = Collections.synchronizedList(new ArrayList<>());
        persisted.add("pre-existing");

        CountDownLatch writerPausedBeforeAcquire = new CountDownLatch(1);
        CountDownLatch resumeWriter = new CountDownLatch(1);
        AtomicBoolean pauseNextAcquire = new AtomicBoolean(true);

        coord.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
            @Override public void onBeforeAcquire() {
                if (pauseNextAcquire.compareAndSet(true, false)) {
                    writerPausedBeforeAcquire.countDown();
                    try {
                        resumeWriter.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            // 1. Writer pauses right before acquiring lock; Zero History toggles ON & wipes; writer resumes -> MUST fail closed.
            Future<Boolean> pausedWriter = pool.submit(() ->
                coord.runIfHistoryAllowed(historyAllowed::get, () -> persisted.add("stale-write")));
            assertTrue(writerPausedBeforeAcquire.await(3, TimeUnit.SECONDS), "Writer paused before acquiring boundary lock");

            coord.applyToggle(enabled -> historyAllowed.set(!enabled), true, persisted::clear);
            assertTrue(!historyAllowed.get(), "Zero History flag flipped synchronously");
            assertTrue(persisted.isEmpty(), "Pre-existing state wiped atomically");

            resumeWriter.countDown();
            assertTrue(!pausedWriter.get(3, TimeUnit.SECONDS), "Paused writer must return false after toggle");
            assertTrue(persisted.isEmpty(), "Zero prohibited data written after toggle");

            // Also verify callIfHistoryAllowed returns fallback when blocked.
            Long id = coord.callIfHistoryAllowed(historyAllowed::get, -1L, () -> {
                persisted.add("stale-call");
                return 42L;
            });
            assertEq(-1L, id, "callIfHistoryAllowed returns fallback while Zero History is ON");
            assertTrue(persisted.isEmpty(), "No data written by blocked callIfHistoryAllowed");

            // 2. Writer already inside lock finishes before applyToggle can proceed; applyToggle then wipes it cleanly.
            historyAllowed.set(true);
            CountDownLatch writerInsideLock = new CountDownLatch(1);
            CountDownLatch allowWriterExit = new CountDownLatch(1);
            AtomicBoolean pauseNextCheck = new AtomicBoolean(true);
            coord.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                @Override public void onBeforeCheck() {
                    if (pauseNextCheck.compareAndSet(true, false)) {
                        writerInsideLock.countDown();
                        try {
                            allowWriterExit.await(3, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            });

            Future<Boolean> inFlightWriter = pool.submit(() ->
                coord.runIfHistoryAllowed(historyAllowed::get, () -> persisted.add("in-flight")));
            assertTrue(writerInsideLock.await(3, TimeUnit.SECONDS), "Writer entered lock");

            CountDownLatch toggleFinished = new CountDownLatch(1);
            Future<?> toggleFuture = pool.submit(() -> {
                coord.applyToggle(enabled -> historyAllowed.set(!enabled), true, persisted::clear);
                toggleFinished.countDown();
            });
            assertTrue(!toggleFinished.await(100, TimeUnit.MILLISECONDS),
                "applyToggle must block until in-flight writer exits boundary lock");

            allowWriterExit.countDown();
            assertTrue(inFlightWriter.get(3, TimeUnit.SECONDS), "In-flight writer allowed before toggle completed");
            toggleFuture.get(3, TimeUnit.SECONDS);
            assertTrue(!historyAllowed.get(), "Zero History enabled after writer exited");
            assertTrue(persisted.isEmpty(), "In-flight write wiped by queued applyToggle");

            // 3. Multi-threaded stress test: zero deadlocks, zero stale writes surviving final ON state.
            coord.setBoundaryListener(null);
            final Object componentLock = new Object();
            AtomicBoolean stop = new AtomicBoolean(false);
            AtomicInteger acceptedWrites = new AtomicInteger(0);
            AtomicInteger blockedWrites = new AtomicInteger(0);
            AtomicInteger violations = new AtomicInteger(0);
            List<Future<?>> workers = new ArrayList<>();

            for (int w = 0; w < 6; w++) {
                final int workerId = w;
                workers.add(pool.submit(() -> {
                    for (int i = 0; i < 150 && !stop.get(); i++) {
                        final int iter = i;
                        boolean ran = coord.runIfHistoryAllowed(historyAllowed::get, () -> {
                            synchronized (componentLock) {
                                if (!historyAllowed.get()) {
                                    violations.incrementAndGet();
                                }
                                persisted.add("w" + workerId + "-" + iter);
                            }
                        });
                        if (ran) {
                            acceptedWrites.incrementAndGet();
                        } else {
                            blockedWrites.incrementAndGet();
                        }
                        if (iter % 5 == 0) {
                            Long res = coord.callIfHistoryAllowed(historyAllowed::get, -1L, () -> {
                                synchronized (componentLock) {
                                    if (!historyAllowed.get()) {
                                        violations.incrementAndGet();
                                    }
                                    persisted.add("c" + workerId + "-" + iter);
                                    return 1L;
                                }
                            });
                            if (res == 1L) acceptedWrites.incrementAndGet();
                            else blockedWrites.incrementAndGet();
                        }
                    }
                }));
            }

            Future<?> toggler = pool.submit(() -> {
                for (int i = 0; i < 60; i++) {
                    boolean nextZero = (i % 2 == 0);
                    coord.applyToggle(enabled -> historyAllowed.set(!enabled), nextZero, () -> {
                        synchronized (componentLock) {
                            persisted.clear();
                        }
                    });
                    if (nextZero && !persisted.isEmpty()) {
                        violations.incrementAndGet();
                    }
                }
            });

            toggler.get(5, TimeUnit.SECONDS);
            for (Future<?> f : workers) {
                f.get(5, TimeUnit.SECONDS);
            }

            // Final authoritative toggle ON must leave zero persisted items.
            coord.applyToggle(enabled -> historyAllowed.set(!enabled), true, () -> {
                synchronized (componentLock) {
                    persisted.clear();
                }
            });
            assertEq(0, violations.get(), "Zero privacy boundary violations under concurrent stress");
            assertTrue(persisted.isEmpty(), "Zero stale writes after final Zero History toggle ON");
            assertTrue(acceptedWrites.get() + blockedWrites.get() > 0, "Stress test exercised writers");
        } finally {
            coord.setBoundaryListener(null);
            pool.shutdownNow();
        }
    }

    private static void testAgentInboxManualWipeAndToggleRaces() throws Exception {
        ZeroHistoryCoordinator shared = ZeroHistoryCoordinator.SHARED;
        shared.setBoundaryListener(null);
        Map<String, AgentInbox.Item> backingStore = new ConcurrentHashMap<>();
        AtomicBoolean historyAllowed = new AtomicBoolean(true);

        AgentInbox inbox = new AgentInbox();
        // Legacy 1-arg Persistence (does NOT override onUpsert(Item, long) or lock SHARED itself):
        // AgentInbox itself must still serialize epoch validation and persistence inside SHARED.
        inbox.setPersistence(new AgentInbox.Persistence() {
            @Override public void onUpsert(AgentInbox.Item item) {
                if (historyAllowed.get()) {
                    backingStore.put(item.id, item);
                }
            }

            @Override public void onClear() {
                backingStore.clear();
            }
        });

        Runnable manualWipeOff = () -> shared.runExclusive(() -> {
            backingStore.clear();
            inbox.clearMemoryOnly();
        });

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            // 1. Paused add() right before SHARED; manual wipe leaves Zero History OFF -> no stale item.
            CountDownLatch pausedAdd = new CountDownLatch(1);
            CountDownLatch resumeAdd = new CountDownLatch(1);
            AtomicBoolean pauseNext = new AtomicBoolean(true);
            shared.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                @Override public void onBeforeAcquire() {
                    if (pauseNext.compareAndSet(true, false)) {
                        pausedAdd.countDown();
                        try { resumeAdd.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    }
                }
            });

            Future<AgentInbox.Item> addFuture = pool.submit(() ->
                inbox.add(AgentInbox.Category.REPORT, "Pre-wipe report", "stale", "https://example.org/pre", 100L));
            assertTrue(pausedAdd.await(3, TimeUnit.SECONDS), "add() paused before acquiring SHARED");

            manualWipeOff.run();
            assertTrue(historyAllowed.get(), "Manual wipe leaves Zero History OFF");
            assertTrue(inbox.list(null, "", true).isEmpty(), "Memory cleared by manual wipe");
            assertTrue(backingStore.isEmpty(), "Backing store cleared by manual wipe");

            resumeAdd.countDown();
            addFuture.get(3, TimeUnit.SECONDS);
            assertTrue(inbox.list(null, "", true).isEmpty(), "No pre-wipe item in memory after resume");
            assertTrue(backingStore.isEmpty(), "No pre-wipe item persisted after manual wipe");

            // 2. Post-wipe item at the new epoch persists cleanly and supports read/archive.
            shared.setBoundaryListener(null);
            AgentInbox.Item post = inbox.add(
                AgentInbox.Category.REPORT, "Post-wipe report", "fresh", "https://example.org/post", 200L);
            assertEq(1, inbox.list(null, "", false).size(), "Post-wipe item visible in memory");
            assertTrue(backingStore.containsKey(post.id), "Post-wipe item persisted at new epoch");
            assertTrue(inbox.markRead(post.id), "markRead succeeds on post-wipe item");
            assertTrue(backingStore.get(post.id).read, "markRead persisted");
            assertEq(0, inbox.unreadCount(), "unreadCount drops after markRead");

            // 3. Paused markRead() and archive() across manual wipe must NOT resurrect wiped row.
            for (boolean archiveCase : new boolean[]{false, true}) {
                shared.setBoundaryListener(null);
                AgentInbox.Item seed = inbox.add(
                    AgentInbox.Category.AUTOMATION, "Seed " + archiveCase, "body", "", 300L + (archiveCase ? 1L : 0L));
                CountDownLatch pausedMut = new CountDownLatch(1);
                CountDownLatch resumeMut = new CountDownLatch(1);
                AtomicBoolean pauseMut = new AtomicBoolean(true);
                shared.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                    @Override public void onBeforeAcquire() {
                        if (pauseMut.compareAndSet(true, false)) {
                            pausedMut.countDown();
                            try { resumeMut.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                        }
                    }
                });
                final String seedId = seed.id;
                Future<Boolean> mutFuture = pool.submit(() ->
                    archiveCase ? inbox.archive(seedId) : inbox.markRead(seedId));
                assertTrue(pausedMut.await(3, TimeUnit.SECONDS),
                    (archiveCase ? "archive()" : "markRead()") + " paused before SHARED");
                manualWipeOff.run();
                resumeMut.countDown();
                mutFuture.get(3, TimeUnit.SECONDS);
                assertTrue(inbox.list(null, "", true).isEmpty(), "Memory empty after wipe during " + (archiveCase ? "archive" : "markRead"));
                assertTrue(backingStore.isEmpty(), "Backing store empty after wipe during " + (archiveCase ? "archive" : "markRead"));
            }

            // 4. Rapid Zero History ON -> OFF toggle while add() is paused before SHARED.
            CountDownLatch pausedToggle = new CountDownLatch(1);
            CountDownLatch resumeToggle = new CountDownLatch(1);
            AtomicBoolean pauseToggle = new AtomicBoolean(true);
            shared.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                @Override public void onBeforeAcquire() {
                    if (pauseToggle.compareAndSet(true, false)) {
                        pausedToggle.countDown();
                        try { resumeToggle.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    }
                }
            });
            Future<AgentInbox.Item> toggleAdd = pool.submit(() ->
                inbox.add(AgentInbox.Category.PRICE_ALERT, "Pre-toggle alert", "stale", "", 400L));
            assertTrue(pausedToggle.await(3, TimeUnit.SECONDS), "add() paused before ON->OFF toggle");

            shared.applyToggle(enabled -> historyAllowed.set(!enabled), true, () -> {
                backingStore.clear();
                inbox.clearMemoryOnly();
            });
            shared.applyToggle(enabled -> historyAllowed.set(!enabled), false, null);
            assertTrue(historyAllowed.get(), "Zero History toggled back OFF");

            resumeToggle.countDown();
            toggleAdd.get(3, TimeUnit.SECONDS);
            assertTrue(inbox.list(null, "", true).isEmpty(), "Memory empty after rapid ON->OFF toggle");
            assertTrue(backingStore.isEmpty(), "Backing store empty after rapid ON->OFF toggle");

            // 5. Writer already inside SHARED (onBeforeCheck) blocks manual wipe until exit, then is wiped.
            CountDownLatch insideShared = new CountDownLatch(1);
            CountDownLatch allowExit = new CountDownLatch(1);
            AtomicBoolean pauseCheck = new AtomicBoolean(true);
            shared.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                @Override public void onBeforeCheck() {
                    if (pauseCheck.compareAndSet(true, false)) {
                        insideShared.countDown();
                        try { allowExit.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    }
                }
            });
            Future<AgentInbox.Item> inFlight = pool.submit(() ->
                inbox.add(AgentInbox.Category.REPORT, "In-flight", "body", "", 500L));
            assertTrue(insideShared.await(3, TimeUnit.SECONDS), "add() entered SHARED");

            CountDownLatch wipeDone = new CountDownLatch(1);
            Future<?> wipeFuture = pool.submit(() -> {
                manualWipeOff.run();
                wipeDone.countDown();
            });
            assertTrue(!wipeDone.await(100, TimeUnit.MILLISECONDS), "Manual wipe waits for in-flight write inside SHARED");
            allowExit.countDown();
            inFlight.get(3, TimeUnit.SECONDS);
            wipeFuture.get(3, TimeUnit.SECONDS);
            assertTrue(inbox.list(null, "", true).isEmpty(), "In-flight item wiped from memory");
            assertTrue(backingStore.isEmpty(), "In-flight item wiped from backing store");

            // 6. Stress test: concurrent add/markRead/archive + manual wipes + rapid toggles (no deadlock, clean final wipe).
            shared.setBoundaryListener(null);
            List<Future<?>> stressFutures = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                final int workerId = w;
                stressFutures.add(pool.submit(() -> {
                    for (int i = 0; i < 120; i++) {
                        AgentInbox.Item it = inbox.add(
                            AgentInbox.Category.AUTOMATION, "S-" + workerId + "-" + i, "b", "", 1000L + i);
                        if (i % 3 == 0) inbox.markRead(it.id);
                        if (i % 5 == 0) inbox.archive(it.id);
                        if (i % 7 == 0) inbox.list(null, "", true);
                    }
                }));
            }
            stressFutures.add(pool.submit(() -> {
                for (int i = 0; i < 60; i++) {
                    if (i % 2 == 0) {
                        manualWipeOff.run();
                    } else {
                        shared.applyToggle(enabled -> historyAllowed.set(!enabled), true, () -> {
                            backingStore.clear();
                            inbox.clearMemoryOnly();
                        });
                        shared.applyToggle(enabled -> historyAllowed.set(!enabled), false, null);
                    }
                }
            }));
            for (Future<?> f : stressFutures) {
                f.get(10, TimeUnit.SECONDS);
            }
            manualWipeOff.run();
            assertTrue(historyAllowed.get(), "Zero History remains OFF after final manual wipe");
            assertTrue(inbox.list(null, "", true).isEmpty(), "Zero stale items in memory after stress wipe");
            assertTrue(backingStore.isEmpty(), "Zero stale items in backing store after stress wipe");

            // 7. 2-arg Persistence overload also receives expectedEpoch matching currentClearEpoch().
            AtomicLong seenEpoch = new AtomicLong(-1L);
            long expected = inbox.currentClearEpoch();
            inbox.setPersistence(new AgentInbox.Persistence() {
                @Override public void onUpsert(AgentInbox.Item item) { throw new AssertionError("Should invoke 2-arg overload"); }
                @Override public void onUpsert(AgentInbox.Item item, long expectedEpoch) {
                    seenEpoch.set(expectedEpoch);
                    if (inbox.isClearEpochCurrent(expectedEpoch)) backingStore.put(item.id, item);
                }
                @Override public void onClear() {}
            });
            AgentInbox.Item epochItem = inbox.add(AgentInbox.Category.BRIEFING, "Epoch check", "ok", "", 2000L);
            assertEq(expected, seenEpoch.get(), "2-arg onUpsert received exact current clearEpoch");
            assertTrue(backingStore.containsKey(epochItem.id), "Epoch-verified item persisted");
        } finally {
            shared.setBoundaryListener(null);
            pool.shutdownNow();
        }
    }

    // ---- Test Helpers ----

    private static final class FakeHttpsConn extends HttpsURLConnection {
        private final int code;
        private final String location;

        FakeHttpsConn(URL url, int code, String location) {
            super(url);
            this.code = code;
            this.location = location;
        }

        public int getResponseCode() { return code; }
        public String getHeaderField(String name) {
            return "Location".equalsIgnoreCase(name) ? location : null;
        }
        public String getCipherSuite() { return "TLS_AES_128_GCM_SHA256"; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() throws SSLPeerUnverifiedException { return new Certificate[0]; }
        public void disconnect() {}
        public boolean usingProxy() { return false; }
        public void connect() {}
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
