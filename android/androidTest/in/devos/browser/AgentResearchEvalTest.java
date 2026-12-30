package in.devos.browser;

import android.content.Context;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import in.devos.browser.agent.AgentActionParser;
import in.devos.browser.agent.AgentCancellationToken;
import in.devos.browser.agent.AgentController;
import in.devos.browser.agent.AgentMode;
import in.devos.browser.agent.AgentPageGuard;
import in.devos.browser.agent.AgentTaskState;
import in.devos.browser.agent.JsActionOutcome;
import in.devos.browser.agent.PageObservation;
import in.devos.browser.agent.PermissionGateway;
import in.devos.browser.agent.ToolRegistry;
import in.devos.browser.agent.ToolResult;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.storage.ZeroHistoryPolicy;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * On-device Android evaluation tests for real WebView DOM observation (labels, tables, dynamic
 * canvas/iframe/PDF limitation reporting, sensitive-field exclusion), ambiguous click outcomes,
 * and end-to-end 3-source read-only research under Zero History privacy guarantees.
 * Uses controlled local HTML fixtures (no external network access).
 */
@RunWith(AndroidJUnit4.class)
public class AgentResearchEvalTest {
    private Context ctx;
    private boolean prevZeroHistory;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        prevZeroHistory = ZeroHistoryPolicy.isZeroHistory(ctx);
    }

    @After
    public void tearDown() {
        ZeroHistoryPolicy.setZeroHistory(ctx, prevZeroHistory);
    }

    @Test
    public void webViewObservationExtractsLabelForTablesAndLimitationCounts() throws Exception {
        final String html = "<html><head><title>Eval Fixture</title></head><body>"
            + "<label for='topic'>Research Topic</label>"
            + "<input id='topic' name='topic' type='text' value=''/>"
            + "<label for='pw'>Password</label>"
            + "<input id='pw' name='password' type='password' value='secret'/>"
            + "<table><tr><th>Metric</th><th>Value</th></tr><tr><td>Latency</td><td>12ms</td></tr></table>"
            + "<canvas width='100' height='40'></canvas>"
            + "<iframe src='about:blank'></iframe>"
            + "<embed type='application/pdf' width='10' height='10'/>"
            + "<a href='https://source1.example/doc'>Doc Link</a>"
            + "</body></html>";

        final AtomicReference<JSONObject> parsedRef = new AtomicReference<>();
        final CountDownLatch loadLatch = new CountDownLatch(1);
        final CountDownLatch evalLatch = new CountDownLatch(1);
        final WebView[] holder = new WebView[1];

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            WebView wv = new WebView(ctx);
            wv.getSettings().setJavaScriptEnabled(true);
            wv.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView view, String url) {
                    loadLatch.countDown();
                }
            });
            holder[0] = wv;
            wv.loadDataWithBaseURL("https://eval-fixture.example/", html, "text/html", "UTF-8", null);
        });
        Assert.assertTrue("WebView fixture load timed out", loadLatch.await(10, TimeUnit.SECONDS));

        final String js = "(function(obs){"
            + "var bad=/password|passwd|otp|totp|2fa|mfa|cvv|cvc|card|credit|debit|ssn|aadhaar|pan|secret|pin|token/i;"
            + "var labelMap={};var lbs=document.querySelectorAll('label[for]');"
            + "for(var lb=0;lb<lbs.length&&lb<80;lb++){var lf=lbs[lb].getAttribute('for');if(lf)labelMap[lf]=(lbs[lb].innerText||'').trim();}"
            + "var els=document.querySelectorAll('a[href],button,input,select,textarea,[role=\"button\"]');"
            + "var elems=[],n=0;"
            + "for(var i=0;i<els.length&&n<40;i++){var e=els[i];"
            + "var tp=(e.type||'').toLowerCase();"
            + "if(tp==='password'||tp==='hidden'||tp==='file')continue;"
            + "var meta=((e.name||'')+' '+(e.id||'')+' '+(labelMap[e.id]||'')).toLowerCase();"
            + "if(e.tagName.toLowerCase()==='input'&&bad.test(meta))continue;"
            + "n++;e.setAttribute('data-bos-id',String(n));e.setAttribute('data-bos-obs',obs);"
            + "var assoc=(e.id&&labelMap[e.id])||'';"
            + "elems.push({id:n,tag:e.tagName.toLowerCase(),txt:(assoc||e.innerText||'').trim()});}"
            + "var tbls=[];var ts=document.querySelectorAll('table');"
            + "for(var ti=0;ti<ts.length&&ti<2;ti++){var trs=ts[ti].querySelectorAll('tr');var rows=[];"
            + "for(var ri=0;ri<trs.length&&ri<6;ri++){var cs=trs[ri].querySelectorAll('th,td');var cells=[];"
            + "for(var ci=0;ci<cs.length&&ci<6;ci++){cells.push((cs[ci].innerText||'').trim());}"
            + "if(cells.length)rows.push(cells.join(' | '));}if(rows.length)tbls.push(rows.join('\\n'));}"
            + "return JSON.stringify({elems:elems,tables:tbls.join('\\n---\\n'),"
            + "canvas:document.querySelectorAll('canvas').length,"
            + "iframes:document.querySelectorAll('iframe').length,"
            + "pdfs:document.querySelectorAll('embed[type*=\"pdf\"],object[type*=\"pdf\"]').length});})('obs-eval-1')";

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
            holder[0].evaluateJavascript(js, raw -> {
                try {
                    Object decoded = new org.json.JSONTokener(raw).nextValue();
                    if (decoded instanceof String) {
                        parsedRef.set(new JSONObject((String) decoded));
                    }
                } catch (Exception ignored) {}
                evalLatch.countDown();
            }));

        Assert.assertTrue("WebView JS eval timed out", evalLatch.await(10, TimeUnit.SECONDS));
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> holder[0].destroy());

        JSONObject obj = parsedRef.get();
        Assert.assertNotNull(obj);
        JSONArray elems = obj.getJSONArray("elems");
        boolean foundTopicLabel = false;
        boolean leakedPassword = false;
        for (int i = 0; i < elems.length(); i++) {
            String txt = elems.getJSONObject(i).optString("txt", "");
            if ("Research Topic".equals(txt)) foundTopicLabel = true;
            if (txt.toLowerCase().contains("password")) leakedPassword = true;
        }
        Assert.assertTrue("label[for] association must bind 'Research Topic'", foundTopicLabel);
        Assert.assertFalse("Password field must be excluded from observations", leakedPassword);
        Assert.assertTrue("Table extraction must capture rows", obj.getString("tables").contains("Latency | 12ms"));
        Assert.assertEquals(1, obj.getInt("canvas"));
        Assert.assertEquals(1, obj.getInt("iframes"));
        Assert.assertEquals(1, obj.getInt("pdfs"));
    }

    @Test
    public void threeSourceResearchWorkflowAndZeroHistoryRespect() {
        ZeroHistoryPolicy.setZeroHistory(ctx, true);
        DevOsDb db = DevOsDb.get(ctx);
        int knowledgeBefore = db.searchKnowledge("", 50).size();

        Map<String, String[]> fixture = new LinkedHashMap<>();
        fixture.put("https://search.example/?q=android", new String[]{
            "Search", "Links below", "https://one.example/a https://two.example/b https://three.example/c"
        });
        fixture.put("https://one.example/a", new String[]{"One", "Fact one: energy efficiency improved.", ""});
        fixture.put("https://two.example/b", new String[]{"Two", "Fact two: thermal throttling still limits CPU.", ""});
        fixture.put("https://three.example/c", new String[]{"Three", "Fact three: Q4_0 helps ARM64 throughput.", ""});

        AtomicReference<String> urlRef = new AtomicReference<>("");
        AtomicInteger turn = new AtomicInteger(0);
        Set<String> readOnly = new HashSet<>(Arrays.asList("search_web", "open_url", "read_page", "extract_links"));
        AgentController ctrl = AgentController.builder()
            .registry(new ToolRegistry())
            .gateway(new PermissionGateway(14, 15_000L, 2, null, null, readOnly, 0, 2000, h -> true, true))
            .minResearchSources(3)
            .planner((g, m, r, mem) -> AgentActionParser.chooseOfflineResearchAction(
                g, urlRef.get(), 3, turn.getAndIncrement(), mem))
            .executor((act, mem, tok) -> {
                if ("search_web".equals(act.tool)) {
                    urlRef.set("https://search.example/?q=android");
                    mem.addVisited(urlRef.get());
                    return ToolResult.okUntrusted("Search loaded", urlRef.get(), "Search", "", false);
                }
                if ("open_url".equals(act.tool)) {
                    String u = act.args.get("url");
                    urlRef.set(u);
                    mem.addVisited(u);
                    return ToolResult.okUntrusted("Opened", u, fixture.get(u)[0], "", false);
                }
                if ("read_page".equals(act.tool)) {
                    String u = urlRef.get();
                    mem.addCitation(u, fixture.get(u)[0], fixture.get(u)[1]);
                    return ToolResult.okUntrusted(fixture.get(u)[1], u, fixture.get(u)[0], "", true);
                }
                if ("extract_links".equals(act.tool)) {
                    return ToolResult.okUntrusted(fixture.get(urlRef.get())[2], urlRef.get(), "Links", "", false);
                }
                return ToolResult.denied("Not read-only");
            })
            .contextProvider(() -> new AgentController.PageContext(urlRef.get(), ""))
            .build();

        AgentController.Result res = ctrl.run("Research Android LLM performance", AgentMode.RESEARCH, new AgentCancellationToken());
        Assert.assertEquals(AgentTaskState.COMPLETED, res.state);
        Assert.assertEquals(3, res.memory.distinctSourceHosts().size());
        Assert.assertTrue(res.report.contains("https://one.example/a"));
        Assert.assertTrue(res.report.contains("https://two.example/b"));
        Assert.assertTrue(res.report.contains("https://three.example/c"));

        // Zero History must refuse saving the report.
        Assert.assertEquals(-1L, db.addKnowledgeIfAllowed("report", "Eval", "", res.report, "agent"));
        Assert.assertEquals(knowledgeBefore, db.searchKnowledge("", 50).size());

        // Ambiguous JS action outcome maps truthfully to OUTCOME_UNKNOWN and is never retryable.
        ToolResult ambig = JsActionOutcome.parse("{\"ok\":true,\"status\":\"partial\"}").toToolResult();
        Assert.assertEquals(ToolResult.Status.OUTCOME_UNKNOWN, ambig.status);
        Assert.assertFalse(ambig.retryable);
    }

    @Test
    public void blockerAndObservationBindingEnforceSafePauses() {
        PageObservation obs = new PageObservation(
            "obs-9", "https://example.org/login", "Sign in", false, true, false,
            "Please sign in to continue", Collections.emptyList(), Collections.emptyList(), "",
            AgentPageGuard.Blocker.LOGIN, "dom", "DOM only", 1L);
        Assert.assertTrue(obs.matchesReference("obs-9", "https://example.org/login"));
        Assert.assertFalse(obs.matchesReference("obs-8", "https://example.org/login"));
        Assert.assertFalse(obs.matchesReference("obs-9", "https://other.example/login"));
        Assert.assertTrue(AgentPageGuard.detectBlocker(obs.url, obs.title, obs.visibleText).shouldAutoPause());
    }
}
