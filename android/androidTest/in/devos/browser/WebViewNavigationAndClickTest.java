package in.devos.browser;

import android.content.Context;
import android.graphics.Bitmap;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import in.devos.browser.agent.AgentCancellationToken;
import in.devos.browser.agent.JsActionOutcome;
import in.devos.browser.agent.NavigationTracker;
import in.devos.browser.agent.ToolResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation tests exercising actual Android System WebView evaluateJavascript encodings,
 * stale observation rejection, and NavigationTracker callback ordering on WebView via forwarding
 * WebViewClient / WebChromeClient hooks.
 */
@RunWith(AndroidJUnit4.class)
public class WebViewNavigationAndClickTest {

    private static final class ForwardingWebViewClient extends WebViewClient {
        private final NavigationTracker tracker;
        private final String tabId;
        private final WebViewClient delegate;
        final List<String> events = Collections.synchronizedList(new ArrayList<>());

        ForwardingWebViewClient(NavigationTracker tracker, String tabId, WebViewClient delegate) {
            this.tracker = tracker;
            this.tabId = tabId;
            this.delegate = delegate;
        }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (request != null && request.isForMainFrame() && request.getUrl() != null) {
                String url = request.getUrl().toString();
                events.add("override:" + url);
                if (!tracker.isRedirectAllowed(tabId, url)) {
                    return true;
                }
            }
            return delegate != null && delegate.shouldOverrideUrlLoading(view, request);
        }

        @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
            events.add("start:" + url);
            tracker.onPageStarted(tabId, url);
            if (delegate != null) delegate.onPageStarted(view, url, icon);
        }

        @Override public void onPageFinished(WebView view, String url) {
            events.add("finish:" + url);
            tracker.onPageFinished(tabId, url);
            if (delegate != null) delegate.onPageFinished(view, url);
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request != null && request.isForMainFrame()) {
                String url = request.getUrl() == null ? "" : request.getUrl().toString();
                String desc = error == null ? "Page load error" : String.valueOf(error.getDescription());
                events.add("error:" + url);
                tracker.onError(tabId, url, desc);
            }
            if (delegate != null) delegate.onReceivedError(view, request, error);
        }

        @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse resp) {
            if (request != null && request.isForMainFrame() && resp != null && resp.getStatusCode() >= 400) {
                String url = request.getUrl() == null ? "" : request.getUrl().toString();
                events.add("httpError:" + resp.getStatusCode() + ":" + url);
                tracker.onError(tabId, url, "HTTP " + resp.getStatusCode());
            }
            if (delegate != null) delegate.onReceivedHttpError(view, request, resp);
        }

        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            events.add("sameDoc:" + url);
            tracker.onSameDocumentUpdate(tabId, url);
            if (delegate != null) delegate.doUpdateVisitedHistory(view, url, isReload);
        }
    }

    private static final class ForwardingWebChromeClient extends WebChromeClient {
        private final NavigationTracker tracker;
        private final String tabId;
        private final WebChromeClient delegate;
        final List<Integer> progresses = Collections.synchronizedList(new ArrayList<>());

        ForwardingWebChromeClient(NavigationTracker tracker, String tabId, WebChromeClient delegate) {
            this.tracker = tracker;
            this.tabId = tabId;
            this.delegate = delegate;
        }

        @Override public void onProgressChanged(WebView view, int newProgress) {
            progresses.add(newProgress);
            tracker.onProgress(tabId, newProgress);
            if (delegate != null) delegate.onProgressChanged(view, newProgress);
        }
    }

    @Test
    public void webViewEvaluateJavascriptJsonStringRoundTripAndStaleRejection() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        CountDownLatch ready = new CountDownLatch(1);
        AtomicReference<WebView> wvRef = new AtomicReference<>();

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            WebView wv = new WebView(ctx);
            wv.getSettings().setJavaScriptEnabled(true);
            wv.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView view, String url) {
                    ready.countDown();
                }
            });
            wvRef.set(wv);
            wv.loadDataWithBaseURL(
                "https://example.org/",
                "<html><body><button id='b' data-bos-id='1' data-bos-obs='obs-1'>Go</button></body></html>",
                "text/html", "UTF-8", null);
        });
        Assert.assertTrue("WebView loaded fixture HTML", ready.await(10, TimeUnit.SECONDS));

        // 1. Stale observation ID must be rejected as STALE (never clicked)
        JsActionOutcome staleOut = evalClick(wvRef.get(), 1, "obs-OLD");
        Assert.assertEquals(JsActionOutcome.Kind.STALE, staleOut.kind);
        Assert.assertFalse(staleOut.toToolResult().retryable);

        // 2. Matching observation ID executes and returns double-encoded JSON string decoded cleanly
        JsActionOutcome okOut = evalClick(wvRef.get(), 1, "obs-1");
        Assert.assertEquals(JsActionOutcome.Kind.EXECUTED, okOut.kind);
        Assert.assertTrue(okOut.toToolResult().isOk());

        // 3. Missing element reports MISSING without retry
        JsActionOutcome missingOut = evalClick(wvRef.get(), 99, "obs-1");
        Assert.assertEquals(JsActionOutcome.Kind.MISSING, missingOut.kind);
        Assert.assertFalse(missingOut.toToolResult().retryable);

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> wvRef.get().destroy());
    }

    @Test
    public void webViewRealClientCallbacksDriveNavigationTrackerSafely() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        NavigationTracker tracker = new NavigationTracker();
        String targetUrl = "https://example.org/redirect-target";
        Set<String> scope = Collections.singleton("example.org");
        long reqId = tracker.begin(
            "wv-real", targetUrl, "https://example.org/initial",
            true, scope, "", true);
        tracker.awaitDispatch(reqId);

        AtomicReference<WebView> wvRef = new AtomicReference<>();
        AtomicReference<ForwardingWebViewClient> clientRef = new AtomicReference<>();
        AtomicReference<ForwardingWebChromeClient> chromeRef = new AtomicReference<>();

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            WebView wv = new WebView(ctx);
            wv.getSettings().setJavaScriptEnabled(true);
            ForwardingWebViewClient fwc = new ForwardingWebViewClient(tracker, "wv-real", null);
            ForwardingWebChromeClient fcc = new ForwardingWebChromeClient(tracker, "wv-real", null);
            wv.setWebViewClient(fwc);
            wv.setWebChromeClient(fcc);
            wvRef.set(wv);
            clientRef.set(fwc);
            chromeRef.set(fcc);
            tracker.markDispatchInitiated(reqId);
            wv.loadDataWithBaseURL(
                targetUrl,
                "<html><body>Loaded target</body></html>",
                "text/html", "UTF-8", null);
        });

        NavigationTracker.Outcome outcome = tracker.await(reqId, 10_000, new AgentCancellationToken());
        Assert.assertTrue("Real WebView callbacks completed navigation: " + outcome.detail, outcome.isOk());
        Assert.assertEquals(targetUrl, outcome.finalUrl);

        // Same-URL reload via real WebView ignores stale pre-dispatch start/progress/finish/error
        long reloadId = tracker.begin("wv-real", targetUrl, targetUrl, true, scope, "", true);
        tracker.awaitDispatch(reloadId);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            clientRef.get().onPageStarted(wvRef.get(), targetUrl, null);
            chromeRef.get().onProgressChanged(wvRef.get(), 40);
            clientRef.get().onPageFinished(wvRef.get(), targetUrl);
            tracker.onError("wv-real", targetUrl, "ERR_STALE_PRE_DISPATCH");
        });
        Assert.assertTrue("Pre-dispatch callbacks ignored on real WebView", tracker.isActive());

        // Track real Chromium callbacks emitted for wv.reload() WITHOUT double-forwarding into tracker.
        java.util.List<String> reloadEvents = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        ForwardingWebViewClient recordingClient = new ForwardingWebViewClient(tracker, "wv-real", new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                reloadEvents.add("start:" + url);
            }
            @Override public void onPageFinished(WebView view, String url) {
                reloadEvents.add("finish:" + url);
            }
        });
        ForwardingWebChromeClient recordingChrome = new ForwardingWebChromeClient(tracker, "wv-real", new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int newProgress) {
                reloadEvents.add("progress:" + newProgress);
            }
        });
        AtomicBoolean wasIdleBeforeReload = new AtomicBoolean(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            wvRef.get().setWebViewClient(recordingClient);
            wvRef.get().setWebChromeClient(recordingChrome);
            clientRef.set(recordingClient);
            chromeRef.set(recordingChrome);
            wasIdleBeforeReload.set(wvRef.get().getProgress() >= 100);
            if (!wasIdleBeforeReload.get()) {
                tracker.markPriorLoadInFlight(reloadId, targetUrl);
            }
            tracker.markDispatchInitiated(reloadId);
            wvRef.get().reload();
        });
        NavigationTracker.Outcome reloadOut = tracker.await(reloadId, 3_000, new AgentCancellationToken());
        android.util.Log.i("WebViewReloadDiag",
            "wasIdle=" + wasIdleBeforeReload.get() + " events=" + reloadEvents
                + " status=" + reloadOut.status + " detail=" + reloadOut.detail);
        // Mirror NavigationTracker's exact ownership proof: matching targetUrl, reset on repeated
        // onPageStarted, strictly monotonic <100% progress after start, and no regression after 100%.
        String targetNoFrag = targetUrl.split("#")[0];
        boolean sawStart = false;
        boolean sawSub100AfterStart = false;
        boolean saw100AfterStart = false;
        int lastProg = -1;
        boolean ambiguous = false;
        boolean sawFinishAfterSub100 = false;
        synchronized (reloadEvents) {
            for (String ev : reloadEvents) {
                if (ev.startsWith("start:")) {
                    String u = ev.substring("start:".length()).split("#")[0];
                    if (targetNoFrag.equals(u)) {
                        sawStart = true;
                        sawSub100AfterStart = false;
                        saw100AfterStart = false;
                        lastProg = -1;
                    }
                } else if (sawStart && ev.startsWith("progress:")) {
                    int p = Integer.parseInt(ev.substring("progress:".length()));
                    if (p < 0) continue;
                    if (saw100AfterStart && p < 100) ambiguous = true;
                    else if (lastProg >= 0 && p < lastProg) ambiguous = true;
                    if (p < 100) sawSub100AfterStart = true;
                    else saw100AfterStart = true;
                    lastProg = Math.max(lastProg, Math.min(100, p));
                } else if (sawSub100AfterStart && ev.startsWith("finish:")) {
                    String u = ev.substring("finish:".length()).split("#")[0];
                    if (targetNoFrag.equals(u)) sawFinishAfterSub100 = true;
                }
            }
        }
        if (wasIdleBeforeReload.get() && sawFinishAfterSub100 && !ambiguous) {
            Assert.assertTrue("Real idle WebView same-URL reload with fresh progress <100% completed: " + reloadOut.detail, reloadOut.isOk());
            Assert.assertEquals(NavigationTracker.Status.SUCCESS, reloadOut.status);
        } else {
            Assert.assertEquals(
                "WebView reload lacking provable post-start <100% progress must return PARTIAL_UNVERIFIED (events=" + reloadEvents + ")",
                NavigationTracker.Status.PARTIAL_UNVERIFIED, reloadOut.status);
            Assert.assertFalse(reloadOut.isOk());
        }

        // Ambiguous same-URL reload via real WebView.reload() when prior load may still be in flight
        long ambiguousId = tracker.begin("wv-real", targetUrl, targetUrl, true, scope, "", true, true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> wvRef.get().reload());
        NavigationTracker.Outcome ambiguousOut = tracker.await(ambiguousId, 10_000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, ambiguousOut.status);
        Assert.assertFalse("Ambiguous same-URL reload must never claim SUCCESS", ambiguousOut.isOk());
        Assert.assertEquals(NavigationTracker.AMBIGUOUS_SAME_URL_DETAIL, ambiguousOut.detail);

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> wvRef.get().destroy());
    }

    @Test
    public void sameUrlReloadRequiresFreshProgressBelow100() {
        NavigationTracker tracker = new NavigationTracker();
        Set<String> scope = Collections.singleton("example.org");
        String pageUrl = "https://example.org/page";

        // 1. Stale onPageStarted + onProgress(100) + onPageFinished WITHOUT onProgress(<100) -> PARTIAL_UNVERIFIED
        long unverifiedId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 100);
        tracker.onPageFinished("wv-1", pageUrl);
        Assert.assertTrue("Reload without progress <100 must remain pending", tracker.isActive());

        NavigationTracker.Outcome unverified = tracker.await(unverifiedId, 150, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, unverified.status);
        Assert.assertFalse(unverified.isOk());

        // 2. Pre-start onProgress(50) does NOT satisfy sawProgressAfterStart requirement
        long preStartProgressId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onProgress("wv-1", 50);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 100);
        tracker.onPageFinished("wv-1", pageUrl);
        Assert.assertTrue("Progress before onPageStarted must not satisfy reload", tracker.isActive());
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(preStartProgressId, 150, new AgentCancellationToken()).status);

        // 3. Invalid negative progress (-1) must NOT be clamped to 0 and satisfy reload
        long negProgressId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", -1);
        tracker.onPageFinished("wv-1", pageUrl);
        Assert.assertTrue("Negative progress must not satisfy reload", tracker.isActive());
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(negProgressId, 150, new AgentCancellationToken()).status);

        // 4. Progress regression after reaching 100% -> PARTIAL_UNVERIFIED (never SUCCESS)
        long regressAfter100Id = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 100);
        tracker.onProgress("wv-1", 40);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome regressAfter100 = tracker.await(regressAfter100Id, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, regressAfter100.status);
        Assert.assertFalse(regressAfter100.isOk());

        // 5. Progress regression mid-load (70 -> 30) on same-URL reload -> PARTIAL_UNVERIFIED (never SUCCESS)
        long regressMidId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 70);
        tracker.onProgress("wv-1", 30);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome regressMid = tracker.await(regressMidId, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, regressMid.status);
        Assert.assertFalse(regressMid.isOk());

        // 6. Repeated onPageStarted resets sawProgressAfterStart
        long repeatedStartId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 35);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onPageFinished("wv-1", pageUrl);
        Assert.assertTrue("Second onPageStarted resets post-start progress requirement", tracker.isActive());
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(repeatedStartId, 150, new AgentCancellationToken()).status);

        // 7. Same-URL reload with NO callbacks at all times out as TIMED_OUT
        long noCallbackId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        NavigationTracker.Outcome timedOut = tracker.await(noCallbackId, 150, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.TIMED_OUT, timedOut.status);
        Assert.assertFalse(timedOut.isOk());

        // 8. Fresh onPageStarted + onProgress(<100) + onPageFinished succeeds
        long verifiedId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 35);
        tracker.onProgress("wv-1", 35);
        tracker.onProgress("wv-1", 100);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome ok = tracker.await(verifiedId, 1000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.SUCCESS, ok.status);
        Assert.assertEquals(pageUrl, ok.finalUrl);

        // 9. Fresh onPageStarted + onProgress(0) + onPageFinished succeeds
        long zeroProgressId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 0);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome zeroOk = tracker.await(zeroProgressId, 1000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.SUCCESS, zeroOk.status);
    }

    @Test
    public void ambiguousSameUrlReloadWhenPriorLoadInFlightReportsPartialUnverified() {
        NavigationTracker tracker = new NavigationTracker();
        Set<String> scope = Collections.singleton("example.org");
        String pageUrl = "https://example.org/page";

        // 1. Explicit 8-arg begin with priorLoadMayBeInFlight=true -> PARTIAL_UNVERIFIED even with full callbacks
        long ambigId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true, true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 50);
        tracker.onProgress("wv-1", 100);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome ambigOut = tracker.await(ambigId, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, ambigOut.status);
        Assert.assertEquals(NavigationTracker.AMBIGUOUS_SAME_URL_DETAIL, ambigOut.detail);
        Assert.assertTrue(ambigOut.ambiguous);
        Assert.assertFalse(ambigOut.isOk());
        ToolResult ambigTool = ambigOut.toToolResult("");
        Assert.assertFalse(ambigTool.isOk());
        Assert.assertFalse("Ambiguous/unverified navigation must NOT auto-retry", ambigTool.retryable);

        // 2. Old in-flight load emits progress(50) + finish without fresh onPageStarted
        long noStartAmbigId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.markPriorLoadInFlight(noStartAmbigId);
        tracker.onProgress("wv-1", 50);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome noStartOut = tracker.await(noStartAmbigId, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, noStartOut.status);
        Assert.assertEquals(NavigationTracker.AMBIGUOUS_SAME_URL_DETAIL, noStartOut.detail);

        // 3. Pre-commit collision: priorUrl was /prev, but in-flight URL was already /page
        long preCommitId = tracker.begin("wv-1", pageUrl, "https://example.org/prev", true, scope, "", true);
        tracker.markPriorLoadInFlight(preCommitId, pageUrl);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 40);
        tracker.onPageFinished("wv-1", pageUrl);
        NavigationTracker.Outcome preCommitOut = tracker.await(preCommitId, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, preCommitOut.status);
        Assert.assertFalse(preCommitOut.isOk());

        // 4. Timeout on ambiguous request reports PARTIAL_UNVERIFIED (not TIMED_OUT)
        long timeoutAmbigId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true);
        tracker.markPriorLoadInFlight(timeoutAmbigId);
        NavigationTracker.Outcome timeoutAmbigOut = tracker.await(timeoutAmbigId, 150, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.PARTIAL_UNVERIFIED, timeoutAmbigOut.status);
        Assert.assertEquals(NavigationTracker.AMBIGUOUS_SAME_URL_DETAIL, timeoutAmbigOut.detail);

        // 5. Cross-URL navigation while a different URL was in flight still succeeds
        long crossId = tracker.begin("wv-1", "https://example.org/b", "https://example.org/a", true, scope, "", true);
        tracker.markPriorLoadInFlight(crossId, "https://example.org/a");
        tracker.onPageStarted("wv-1", "https://example.org/b");
        tracker.onProgress("wv-1", 60);
        tracker.onPageFinished("wv-1", "https://example.org/b");
        Assert.assertEquals(
            NavigationTracker.Status.SUCCESS,
            tracker.await(crossId, 500, new AgentCancellationToken()).status);

        // 6. Safety / scope block still takes precedence over ownershipAmbiguous
        long blockedAmbigId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true, true);
        Assert.assertFalse(tracker.isRedirectAllowed("wv-1", "https://evil.other/phish"));
        Assert.assertEquals(
            NavigationTracker.Status.BLOCKED_SCOPE,
            tracker.await(blockedAmbigId, 500, new AgentCancellationToken()).status);

        long unsafeAmbigId = tracker.begin("wv-1", pageUrl, pageUrl, true, scope, "", true, true);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onPageStarted("wv-1", "http://example.org/downgraded");
        Assert.assertEquals(
            NavigationTracker.Status.BLOCKED_UNSAFE,
            tracker.await(unsafeAmbigId, 500, new AgentCancellationToken()).status);

        // 7. goBack-style empty expectedUrl catches ambiguous landing on in-flight URL
        long backAmbigId = tracker.begin("wv-1", "", "https://example.org/current", true, scope, "", true);
        tracker.markPriorLoadInFlight(backAmbigId, pageUrl);
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 50);
        tracker.onPageFinished("wv-1", pageUrl);
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(backAmbigId, 500, new AgentCancellationToken()).status);

        // 8. onUrlNormalized returns false on unsafe/out-of-scope URL and marks ambiguous reload on clean match
        long normBlockedId = tracker.begin("wv-1", pageUrl + "?utm_source=x", "", true, scope, "", true);
        Assert.assertTrue(tracker.onUrlNormalized("wv-1", pageUrl + "?utm_source=x", pageUrl + "?utm_source=x"));
        Assert.assertFalse(tracker.onUrlNormalized("wv-1", pageUrl + "?utm_source=x", "https://evil.other/clean"));
        Assert.assertEquals(
            NavigationTracker.Status.BLOCKED_SCOPE,
            tracker.await(normBlockedId, 500, new AgentCancellationToken()).status);

        long normUnsafeId = tracker.begin("wv-1", pageUrl + "?utm_source=x", "", true, scope, "", true);
        Assert.assertFalse(tracker.onUrlNormalized("wv-1", pageUrl + "?utm_source=x", "http://example.org/page"));
        Assert.assertEquals(
            NavigationTracker.Status.BLOCKED_UNSAFE,
            tracker.await(normUnsafeId, 500, new AgentCancellationToken()).status);

        long normReloadAmbigId = tracker.begin("wv-1", pageUrl + "?utm_source=x", pageUrl, true, scope, "", true, true);
        Assert.assertTrue(tracker.onUrlNormalized("wv-1", pageUrl + "?utm_source=x", pageUrl));
        tracker.onPageStarted("wv-1", pageUrl);
        tracker.onProgress("wv-1", 50);
        tracker.onPageFinished("wv-1", pageUrl);
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(normReloadAmbigId, 500, new AgentCancellationToken()).status);

        // 9. bindTab preserves ownershipAmbiguous and priorInFlightUrls across tab rebinding
        long bindAmbigId = tracker.begin("", pageUrl, "https://example.org/prev", true, scope, "", true);
        tracker.awaitDispatch(bindAmbigId);
        tracker.markPriorLoadInFlight(bindAmbigId, pageUrl);
        tracker.bindTab(bindAmbigId, "wv-2");
        tracker.markDispatchInitiated(bindAmbigId);
        tracker.onPageStarted("wv-2", pageUrl);
        tracker.onProgress("wv-2", 50);
        tracker.onPageFinished("wv-2", pageUrl);
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(bindAmbigId, 500, new AgentCancellationToken()).status);
    }

    @Test
    public void redirectsScopeAndOneTimeExactApproval() {
        NavigationTracker tracker = new NavigationTracker();
        Set<String> scope = Collections.singleton("example.org");

        // Multi-hop redirect chain A -> B -> C ignores stale finishes and errors for A and B
        long redirId = tracker.begin(
            "wv-1", "https://example.org/start", "https://example.org/prev",
            true, scope, "", true);
        tracker.onPageStarted("wv-1", "https://example.org/start");
        Assert.assertTrue(tracker.isRedirectAllowed("wv-1", "https://hop.example.org/mid"));
        tracker.onPageStarted("wv-1", "https://hop.example.org/mid");
        Assert.assertTrue(tracker.isRedirectAllowed("wv-1", "https://sub.example.org/final"));
        tracker.onError("wv-1", "https://example.org/start", "ERR_ABORTED");
        tracker.onError("wv-1", "https://hop.example.org/mid", "ERR_ABORTED");
        tracker.onPageFinished("wv-1", "https://example.org/start");
        tracker.onPageFinished("wv-1", "https://hop.example.org/mid");
        Assert.assertTrue("Stale errors/finishes for earlier hops must be ignored", tracker.isActive());
        tracker.onPageStarted("wv-1", "https://sub.example.org/final");
        tracker.onPageFinished("wv-1", "https://sub.example.org/final");
        NavigationTracker.Outcome redirOut = tracker.await(redirId, 1000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.REDIRECTED_OK, redirOut.status);
        Assert.assertEquals("https://sub.example.org/final", redirOut.finalUrl);
        Assert.assertEquals(2, redirOut.redirects.size());

        // Same-URL reload that redirects to B allows progress reset and finishes REDIRECTED_OK
        long reloadRedirId = tracker.begin(
            "wv-1", "https://example.org/start", "https://example.org/start",
            true, scope, "", true);
        tracker.onPageStarted("wv-1", "https://example.org/start");
        tracker.onProgress("wv-1", 60);
        Assert.assertTrue(tracker.isRedirectAllowed("wv-1", "https://example.org/moved"));
        tracker.onPageStarted("wv-1", "https://example.org/moved");
        tracker.onProgress("wv-1", 20);
        tracker.onPageFinished("wv-1", "https://example.org/moved");
        NavigationTracker.Outcome reloadRedirOut = tracker.await(reloadRedirId, 1000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.REDIRECTED_OK, reloadRedirOut.status);
        Assert.assertEquals("https://example.org/moved", reloadRedirOut.finalUrl);

        // Server-side redirect caught in onPageStarted (bypassing shouldOverrideUrlLoading)
        long serverRedirBlocked = tracker.begin(
            "wv-1", "https://example.org/start", "", true, scope, "", true);
        tracker.onPageStarted("wv-1", "https://evil.other/phish");
        Assert.assertEquals(
            NavigationTracker.Status.BLOCKED_SCOPE,
            tracker.await(serverRedirBlocked, 500, new AgentCancellationToken()).status);

        // Out-of-scope redirect is blocked
        long blockedId = tracker.begin(
            "wv-1", "https://example.org/start", "", true, scope, "", true);
        Assert.assertFalse(tracker.isRedirectAllowed("wv-1", "https://evil.other/phish"));
        NavigationTracker.Outcome blockedOut = tracker.await(blockedId, 1000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.BLOCKED_SCOPE, blockedOut.status);

        // One-time exactApprovedUrl allows only that exact destination
        long exactId = tracker.begin(
            "wv-1", "https://approved.example/path", "",
            true, scope, "https://approved.example/path", true);
        Assert.assertTrue(tracker.isRedirectAllowed("wv-1", "https://approved.example/path"));
        Assert.assertFalse(tracker.isRedirectAllowed("wv-1", "https://approved.example/other"));
        NavigationTracker.Outcome exactBlocked = tracker.await(exactId, 1000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.BLOCKED_SCOPE, exactBlocked.status);
    }

    @Test
    public void overlappingRequestsTabSwitchErrorsAndCancellation() {
        NavigationTracker tracker = new NavigationTracker();
        Set<String> scope = Collections.singleton("example.org");

        // Overlapping request supersedes previous
        long firstId = tracker.begin(
            "wv-1", "https://example.org/first", "", true, scope, "", true);
        long secondId = tracker.begin(
            "", "https://example.org/second", "", true, scope, "", true);
        tracker.awaitDispatch(secondId);

        NavigationTracker.Outcome firstOut = tracker.await(firstId, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.CANCELLED, firstOut.status);

        // bindTab binds to wv-2; pre-dispatch and wrong-tab callbacks are ignored
        tracker.bindTab(secondId, "wv-2");
        tracker.onPageStarted("wv-2", "https://example.org/second");
        tracker.onProgress("wv-2", 50);
        tracker.onPageFinished("wv-2", "https://example.org/second");
        tracker.onError("wv-2", "https://example.org/second", "ERR_STALE");
        Assert.assertTrue("Pre-dispatch callbacks must be ignored", tracker.isActiveForTab("wv-2"));

        tracker.markDispatchInitiated(secondId);
        tracker.onPageStarted("wv-1", "https://example.org/second");
        tracker.onPageFinished("wv-1", "https://example.org/second");
        Assert.assertTrue("Callbacks from wrong tab must be ignored", tracker.isActiveForTab("wv-2"));

        // Late error for priorUrl after new load started is ignored
        long errTestId = tracker.begin(
            "wv-2", "https://example.org/next", "https://example.org/prev", true, scope, "", true);
        tracker.onPageStarted("wv-2", "https://example.org/next");
        tracker.onError("wv-2", "https://example.org/prev", "ERR_ABORTED");
        Assert.assertTrue("Late error for priorUrl must be ignored", tracker.isActive());

        // Main-frame error for active URL fails immediately
        tracker.onError("wv-2", "https://example.org/next", "HTTP 500");
        NavigationTracker.Outcome errOut = tracker.await(errTestId, 500, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.FAILED, errOut.status);

        // Partial progress timeout reports PARTIAL_UNVERIFIED; unstarted timeout reports TIMED_OUT
        long partialId = tracker.begin(
            "wv-2", "https://example.org/slow-partial", "", true, scope, "", true);
        tracker.onPageStarted("wv-2", "https://example.org/slow-partial");
        tracker.onProgress("wv-2", 55);
        Assert.assertEquals(
            NavigationTracker.Status.PARTIAL_UNVERIFIED,
            tracker.await(partialId, 120, new AgentCancellationToken()).status);

        long unstartedId = tracker.begin(
            "wv-2", "https://example.org/slow-none", "", true, scope, "", true);
        Assert.assertEquals(
            NavigationTracker.Status.TIMED_OUT,
            tracker.await(unstartedId, 120, new AgentCancellationToken()).status);

        // Cancellation token cancels wait cleanly
        long cancelId = tracker.begin(
            "wv-2", "https://example.org/slow", "", true, scope, "", true);
        AgentCancellationToken token = new AgentCancellationToken();
        token.cancel();
        NavigationTracker.Outcome cancelOut = tracker.await(cancelId, 1000, token);
        Assert.assertEquals(NavigationTracker.Status.CANCELLED, cancelOut.status);
    }

    @Test
    public void navigationTrackerIgnoresOldFinishAndHonorsPreRegisteredSearch() {
        NavigationTracker tracker = new NavigationTracker();
        long reqId = tracker.begin(
            "wv-1", "https://example.org/new", "https://example.org/old",
            true, Collections.singleton("example.org"), "", true);
        // Simulate old page finish arriving before new page starts
        tracker.onPageFinished("wv-1", "https://example.org/old");
        Assert.assertTrue("Old pre-start finish must not complete request", tracker.isActive());

        tracker.onPageStarted("wv-1", "https://example.org/new");
        // Simulate late old finish arriving after new page starts
        tracker.onPageFinished("wv-1", "https://example.org/old");
        Assert.assertTrue("Old post-start finish must not complete request", tracker.isActive());

        tracker.onProgress("wv-1", 100);
        tracker.onPageFinished("wv-1", "https://example.org/new");
        NavigationTracker.Outcome outcome = tracker.await(reqId, 2000, new AgentCancellationToken());
        Assert.assertEquals(NavigationTracker.Status.SUCCESS, outcome.status);
        Assert.assertEquals("https://example.org/new", outcome.finalUrl);
    }

    private JsActionOutcome evalClick(WebView wv, int id, String obsId) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JsActionOutcome> out = new AtomicReference<>();
        String js = "(function(id,obs){"
            + "var anyEl=document.querySelector('[data-bos-id=\"'+id+'\"]');"
            + "var e=document.querySelector('[data-bos-id=\"'+id+'\"][data-bos-obs=\"'+obs+'\"]');"
            + "if(!e){if(anyEl)return JSON.stringify({ok:false,status:'stale',msg:'Stale element'});"
            + "return JSON.stringify({ok:false,status:'missing',msg:'Missing element'});}"
            + "e.click();return JSON.stringify({ok:true,status:'executed',msg:'Clicked ['+id+']'});"
            + "})(" + id + ",'" + obsId + "')";
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
            wv.evaluateJavascript(js, raw -> {
                out.set(JsActionOutcome.parse(raw));
                latch.countDown();
            }));
        Assert.assertTrue("JS callback returned", latch.await(5, TimeUnit.SECONDS));
        return out.get();
    }
}
