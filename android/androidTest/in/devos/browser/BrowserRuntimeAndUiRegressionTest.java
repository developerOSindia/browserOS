package in.devos.browser;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.engine.BookmarkStore;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.privacy.SitePermissionPolicy;
import in.devos.browser.storage.DevOsDb;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation tests covering:
 * - Real WebView SRC_IMAGE_ANCHOR_TYPE linked-image & inline data: thumbnail resolution + guest menu isolation
 * - WebView onPermissionRequest (unsupported denial, cancel, stale generation, remembered BLOCK, concurrent queue)
 * - onRenderProcessGone safe recovery (returns true, cleanup, home fallback) & onTrimMemory
 * - Bookmark HTML/JSON round-trip including >512 KB JSON backup
 * - Player.java local WAV playback, 0.25x-4x speed, async external SRT load & delayed temp SRT cleanup
 */
@RunWith(AndroidJUnit4.class)
public final class BrowserRuntimeAndUiRegressionTest {

    private String savedPermRules;

    private void snapshotPermPrefs(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("devos_site_permissions", Context.MODE_PRIVATE);
        savedPermRules = p.getString("rules", null);
    }

    @After
    public void restorePermPrefs() {
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences p = ctx.getSharedPreferences("devos_site_permissions", Context.MODE_PRIVATE);
        if (savedPermRules == null) p.edit().remove("rules").commit();
        else p.edit().putString("rules", savedPermRules).commit();
    }

    @Test
    public void srcImageAnchorResolvesLinkSeparatelyFromImageAndGuestHidesWriteActions() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        snapshotPermPrefs(ctx);
        final CountDownLatch pageLatch = new CountDownLatch(1);
        final CountDownLatch hrefLatch = new CountDownLatch(1);
        final CountDownLatch inlineLatch = new CountDownLatch(1);
        final AtomicReference<String> linkedUrl = new AtomicReference<>("");
        final AtomicReference<String> linkedSrc = new AtomicReference<>("");
        final AtomicReference<String> inlineUrl = new AtomicReference<>("");
        final AtomicReference<String> inlineSrc = new AtomicReference<>("");

        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            final AtomicReference<WebView> wvRef = new AtomicReference<>();
            scenario.onActivity(b -> {
                // Directly verify Browser.resolveImageAnchorHref() dispatch logic
                android.os.Bundle linkedBundle = new android.os.Bundle();
                linkedBundle.putString("url", "https://example.org/watch?v=42");
                linkedBundle.putString("src", "https://cdn.example.org/thumb.jpg");
                String[] r1 = Browser.resolveImageAnchorHref(linkedBundle, "https://cdn.example.org/thumb.jpg");
                Assert.assertEquals("https://example.org/watch?v=42", r1[0]);
                Assert.assertEquals("https://cdn.example.org/thumb.jpg", r1[1]);

                android.os.Bundle inlineBundle = new android.os.Bundle();
                inlineBundle.putString("url", "https://example.org/video/inline");
                inlineBundle.putString("src", "data:image/png;base64,AAAA");
                String[] r2 = Browser.resolveImageAnchorHref(inlineBundle, "data:image/png;base64,AAAA");
                Assert.assertEquals("https://example.org/video/inline", r2[0]);
                Assert.assertNull("data: src rejected as downloadable image", r2[1]);

                android.os.Bundle httpImgBundle = new android.os.Bundle();
                httpImgBundle.putString("url", "https://example.org/page");
                httpImgBundle.putString("src", "http://insecure.example.org/img.png");
                String[] r3 = Browser.resolveImageAnchorHref(httpImgBundle, "http://insecure.example.org/img.png");
                Assert.assertEquals("https://example.org/page", r3[0]);
                Assert.assertNull("http: src rejected", r3[1]);

                android.os.Bundle jsLinkBundle = new android.os.Bundle();
                jsLinkBundle.putString("url", "javascript:alert(1)");
                jsLinkBundle.putString("src", "https://cdn.example.org/safe.png");
                String[] r4 = Browser.resolveImageAnchorHref(jsLinkBundle, "https://cdn.example.org/safe.png");
                Assert.assertNull("javascript: link rejected", r4[0]);
                Assert.assertEquals("https://cdn.example.org/safe.png", r4[1]);

                // Verify guest vs regular menu action isolation
                List<String> regLink = b.buildLinkContextMenuLabels(false, true);
                List<String> guestLink = b.buildLinkContextMenuLabels(true, true);
                Assert.assertTrue("regular link menu has Save bookmark", regLink.contains(b.t("Save bookmark", "बुकमार्क सहेजें")));
                Assert.assertTrue("regular link menu has Download image", regLink.contains(b.t("Download image", "इमेज डाउनलोड करें")));
                Assert.assertFalse("guest link menu hides Save bookmark", guestLink.contains(b.t("Save bookmark", "बुकमार्क सहेजें")));
                Assert.assertFalse("guest link menu hides Download image", guestLink.contains(b.t("Download image", "इमेज डाउनलोड करें")));
                Assert.assertFalse("guest image menu hides Download image",
                    b.buildImageContextMenuLabels(true).contains(b.t("Download image", "इमेज डाउनलोड करें")));

                WebView wv = new WebView(b);
                wv.getSettings().setJavaScriptEnabled(true);
                wv.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override public void onPageFinished(WebView view, String url) {
                        pageLatch.countDown();
                    }
                });
                b.stage.addView(wv, 400, 400);
                String html = "<!doctype html><html><body>"
                    + "<a id='linked' href='https://example.org/watch?v=42&amp;utm_source=feed'>"
                    + "<img src='https://cdn.example.org/thumb.jpg' width='200' height='120'></a>"
                    + "<a id='inline' href='https://example.org/video/inline'>"
                    + "<img src='data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==' width='200' height='120'></a>"
                    + "</body></html>";
                wv.loadDataWithBaseURL("https://example.org/", html, "text/html", "UTF-8", null);
                wvRef.set(wv);
            });

            Assert.assertTrue("test HTML loaded", pageLatch.await(15, TimeUnit.SECONDS));
            scenario.onActivity(b -> {
                WebView wv = wvRef.get();
                wv.evaluateJavascript("document.getElementById('linked').focus();", val -> {
                    Handler h = new Handler(Looper.getMainLooper(), msg -> {
                        linkedUrl.set(msg.getData().getString("url", ""));
                        linkedSrc.set(msg.getData().getString("src", ""));
                        hrefLatch.countDown();
                        return true;
                    });
                    wv.requestFocusNodeHref(h.obtainMessage());
                });
            });
            Assert.assertTrue("linked href resolved", hrefLatch.await(10, TimeUnit.SECONDS));
            Assert.assertEquals("https://example.org/watch?v=42&utm_source=feed", linkedUrl.get());
            Assert.assertEquals("https://example.org/watch?v=42", PrivacyEngine.stripTrackingParams(linkedUrl.get()));
            // Verify inline data: thumbnail anchor returns link href while data: src is non-https
            scenario.onActivity(b -> {
                WebView wv = wvRef.get();
                wv.evaluateJavascript("document.getElementById('inline').focus();", val -> {
                    Handler h = new Handler(Looper.getMainLooper(), msg -> {
                        inlineUrl.set(msg.getData().getString("url", ""));
                        inlineSrc.set(msg.getData().getString("src", ""));
                        inlineLatch.countDown();
                        return true;
                    });
                    wv.requestFocusNodeHref(h.obtainMessage());
                });
            });
            Assert.assertTrue("inline href resolved", inlineLatch.await(10, TimeUnit.SECONDS));
            Assert.assertEquals("https://example.org/video/inline", inlineUrl.get());
            Assert.assertFalse("inline thumbnail src is not https", inlineSrc.get().startsWith("https://"));

            scenario.onActivity(b -> {
                WebView wv = wvRef.get();
                b.stage.removeView(wv);
                wv.destroy();
            });
        }
    }

    @Test
    public void webViewPermissionsHandleUnsupportedCancelStaleBlockAndConcurrency() {
        Context ctx = ApplicationProvider.getApplicationContext();
        snapshotPermPrefs(ctx);
        ctx.getSharedPreferences("devos_site_permissions", Context.MODE_PRIVATE).edit().remove("rules").commit();

        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            final AtomicReference<FakePermReq> staleRef = new AtomicReference<>();
            scenario.onActivity(b -> {
                b.sitePermissionPolicy.clearPersistent();
                b.sitePermissionPolicy.clearSession();
                b.openInternal("https://example.org/", true, null);
                WebView w = b.current;
                Assert.assertNotNull("active tab created", w);
                // Prevent async network navigation to example.org from firing onPageStarted mid-test
                // and bumping tabPageGen during waitForIdleSync().
                w.stopLoading();
                WebChromeClient chrome = w.getWebChromeClient();
                Assert.assertNotNull("WebChromeClient attached", chrome);

                // 1) Unsupported resource denied immediately
                FakePermReq midi = new FakePermReq("https://meet.example.org", new String[]{PermissionRequest.RESOURCE_MIDI_SYSEX});
                chrome.onPermissionRequest(midi);
                Assert.assertTrue("unsupported permission denied", midi.denied.get());
                Assert.assertFalse("unsupported permission not granted", midi.granted.get());

                // 2) Cancel dismisses prompt and clears pending state
                FakePermReq camMic = new FakePermReq("https://meet.example.org",
                    new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE, PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                chrome.onPermissionRequest(camMic);
                Assert.assertNotNull("permission dialog shown", b.activePermDialog);
                Assert.assertSame(camMic, b.pendingWvPermRequest);
                chrome.onPermissionRequestCanceled(camMic);
                Assert.assertNull("dialog cleared on cancel", b.activePermDialog);
                Assert.assertNull("pending request cleared on cancel", b.pendingWvPermRequest);

                // 3) Stale navigation generation rejects grant when Allow is pressed after navigation
                FakePermReq staleReq = new FakePermReq("https://meet.example.org",
                    new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                chrome.onPermissionRequest(staleReq);
                Assert.assertNotNull(b.activePermDialog);
                b.tabPageGen.put(w, b.tabPageGen.getOrDefault(w, 0L) + 1L);
                b.activePermDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
                staleRef.set(staleReq);
            });
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(b -> {
                FakePermReq staleReq = staleRef.get();
                Assert.assertTrue("stale request denied on Allow", staleReq.denied.get());
                Assert.assertFalse("stale request never granted", staleReq.granted.get());
                WebView w = b.current;
                WebChromeClient chrome = w.getWebChromeClient();

                // 4) Remembered BLOCK rule denies silently without dialog
                b.sitePermissionPolicy.setDecision("https://blocked.example.org",
                    SitePermissionPolicy.PermissionType.CAMERA, SitePermissionPolicy.Decision.BLOCK, false);
                FakePermReq blocked = new FakePermReq("https://blocked.example.org",
                    new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                chrome.onPermissionRequest(blocked);
                Assert.assertTrue("blocked camera denied immediately", blocked.denied.get());
                Assert.assertNull("no dialog for remembered BLOCK", b.activePermDialog);

                // 5) Overwriting open dialog denies prior request rather than leaking it
                FakePermReq first = new FakePermReq("https://one.example.org", new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                FakePermReq second = new FakePermReq("https://two.example.org", new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                chrome.onPermissionRequest(first);
                chrome.onPermissionRequest(second);
                Assert.assertTrue("superseded permission request denied", first.denied.get());
                Assert.assertSame("second request now active", second, b.pendingWvPermRequest);
                b.cancelPendingMediaPermission();

                // 6) Geolocation hide prompt cancels cleanly
                final AtomicBoolean geoCalled = new AtomicBoolean(false);
                final AtomicBoolean geoAllow = new AtomicBoolean(true);
                GeolocationPermissions.Callback geoCb = (origin, allow, retain) -> {
                    geoCalled.set(true);
                    geoAllow.set(allow);
                };
                chrome.onGeolocationPermissionsShowPrompt("https://maps.example.org", geoCb);
                Assert.assertNotNull("geo dialog shown", b.activeGeoDialog);
                chrome.onGeolocationPermissionsHidePrompt();
                Assert.assertTrue("geo callback invoked on hide", geoCalled.get());
                Assert.assertFalse("geo denied on hide", geoAllow.get());
                Assert.assertNull("geo dialog cleared", b.activeGeoDialog);

                // 7) Regular persistent ALLOW never leaks into guest mode lookups
                b.sitePermissionPolicy.setDecision("https://allow.example.org",
                    SitePermissionPolicy.PermissionType.MICROPHONE, SitePermissionPolicy.Decision.ALLOW, false);
                Assert.assertEquals(SitePermissionPolicy.Decision.ASK,
                    b.sitePermissionPolicy.getDecision("https://allow.example.org",
                        SitePermissionPolicy.PermissionType.MICROPHONE, true));

                // 8) Concurrent queued permission callbacks are both retained in FIFO queue
                final List<String> order = new ArrayList<>();
                b.pendingNextPermQueue.addLast(() -> order.add("media"));
                b.pendingNextPermQueue.addLast(() -> order.add("geo"));
                Assert.assertEquals(2, b.pendingNextPermQueue.size());
                b.pendingNextPermQueue.pollFirst().run();
                b.pendingNextPermQueue.pollFirst().run();
                Assert.assertEquals(Arrays.asList("media", "geo"), order);

                // 9) In-flight OS geolocation prompt is NOT overwritten by a second origin prompt,
                //    and cancelPendingGeoPermission drains the queued follow-up cleanly.
                final AtomicBoolean geo1Denied = new AtomicBoolean(false);
                final AtomicBoolean geo2Shown = new AtomicBoolean(false);
                GeolocationPermissions.Callback geo1 = (o, allow, retain) -> {
                    if (!allow) geo1Denied.set(true);
                };
                GeolocationPermissions.Callback geo2 = (o, allow, retain) -> geo2Shown.set(true);
                b.pendingGeoCallback = geo1;
                b.pendingGeoOrigin = "https://first.example.org";
                b.pendingGeoAwaitingOsResult = true;
                b.pendingNextPermQueue.clear();
                chrome.onGeolocationPermissionsShowPrompt("https://second.example.org", geo2);
                Assert.assertSame("in-flight geo callback must not be overwritten", geo1, b.pendingGeoCallback);
                Assert.assertFalse("in-flight geo callback must not be prematurely denied", geo1Denied.get());
                Assert.assertEquals("second geo prompt queued", 1, b.pendingNextPermQueue.size());
                b.cancelPendingGeoPermission();
                Assert.assertTrue("first geo canceled cleanly", geo1Denied.get());
                Assert.assertFalse("flag reset on cancel", b.pendingGeoAwaitingOsResult);
            });
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(b -> {
                Assert.assertNotNull("queued second geo prompt drained after cancel", b.activeGeoDialog);
                b.cancelPendingGeoPermission();
            });
        }
    }

    @Test
    public void renderProcessGoneRecoversSafelyAndTrimMemorySleepsInactiveUnpinnedTabs() {
        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            scenario.onActivity(b -> {
                b.openInternal("https://example.org/", true, null);
                WebView tab1 = b.current;
                Assert.assertNotNull(tab1);
                b.tabHosts.put(tab1, "example.org");
                b.tabGroups.put(tab1, "Work");
                b.mutedTabs.add(tab1);
                b.pinnedTabs.add(tab1);

                boolean handled = tab1.getWebViewClient().onRenderProcessGone(tab1, null);
                Assert.assertTrue("onRenderProcessGone returns true to prevent crash", handled);
                Assert.assertFalse("crashed tab removed from tabs", b.tabs.contains(tab1));
                Assert.assertNull("current cleared or reset to home", b.current);
                Assert.assertFalse("tab metadata cleaned", b.tabHosts.containsKey(tab1));
                Assert.assertFalse("muted state cleaned", b.mutedTabs.contains(tab1));
                Assert.assertFalse("pinned state cleaned", b.pinnedTabs.contains(tab1));
                Assert.assertFalse("group state cleaned", b.tabGroups.containsKey(tab1));

                // Test onTrimMemory with 3 distinct tabs: unpinned bg, pinned bg, and active
                b.home();
                b.openInternal("https://example.org/bg-unpinned", true, null);
                WebView unpinnedBg = b.current;
                b.home();
                b.openInternal("https://example.org/bg-pinned", true, null);
                WebView pinnedBg = b.current;
                b.pinnedTabs.add(pinnedBg);
                b.home();
                b.openInternal("https://example.org/active", true, null);
                WebView activeTab = b.current;
                Assert.assertNotSame("distinct bg/pinned tabs", unpinnedBg, pinnedBg);
                Assert.assertNotSame("distinct bg/active tabs", unpinnedBg, activeTab);
                b.sleepingTabs.clear();
                b.recentlyClosed.clear();
                for (int i = 0; i < 8; i++) b.recentlyClosed.add("https://example.org/closed-" + i);

                b.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
                Assert.assertFalse("UI_HIDDEN must not sleep unpinned background tab", b.sleepingTabs.contains(unpinnedBg));
                Assert.assertEquals("UI_HIDDEN must not trim recentlyClosed", 8, b.recentlyClosed.size());

                b.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND);
                Assert.assertTrue("unpinned background tab slept", b.sleepingTabs.contains(unpinnedBg));
                Assert.assertFalse("pinned tab not slept", b.sleepingTabs.contains(pinnedBg));
                Assert.assertFalse("active tab not slept", b.sleepingTabs.contains(activeTab));
                Assert.assertTrue("recentlyClosed trimmed <= 5", b.recentlyClosed.size() <= 5);
            });
        }
    }

    @Test
    public void bookmarkLargeJsonAndHtmlRoundTripInDb() {
        Context ctx = ApplicationProvider.getApplicationContext();
        DevOsDb db = DevOsDb.get(ctx);
        List<BookmarkStore.Entry> seed = new ArrayList<>();
        List<String> cleanupUrls = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String u = "https://rt-bm-" + i + ".example.org/path?a=1&b=2";
            cleanupUrls.add(u);
            seed.add(new BookmarkStore.Entry(u, "Title & <" + i + ">", i == 2 ? "Work/Nested" : "Work", i == 0, i, 1700000000000L + i));
        }
        db.bulkRemoveBookmarks(cleanupUrls);
        try {
            String html = BookmarkStore.exportNetscapeHtml(seed);
            BookmarkStore.ImportResult htmlRes = BookmarkStore.parseNetscapeHtml(html, Collections.emptySet());
            Assert.assertEquals(3, htmlRes.entries.size());
            Assert.assertEquals(3, db.importBookmarks(htmlRes.entries));
            Assert.assertEquals(0, db.importBookmarks(htmlRes.entries)); // duplicate-safe

            // Verify >512 KB JSON round-trip on Android runtime too
            List<BookmarkStore.Entry> large = new ArrayList<>();
            String pad = "AndroidBackupItem " + "X".repeat(120);
            for (int i = 0; i < 2400; i++) {
                large.add(new BookmarkStore.Entry("https://big" + (i % 40) + ".example.org/" + i, pad + i, "Bulk/Sub", i % 4 == 0, i, 1700000000000L + i));
            }
            String json = BookmarkStore.toJson(large);
            Assert.assertTrue("JSON >512 KB: " + json.length(), json.length() > 512 * 1024);
            BookmarkStore.ImportResult jsonRes = BookmarkStore.parseJson(json, Collections.emptySet());
            Assert.assertEquals(2400, jsonRes.entries.size());
            Assert.assertEquals(0, jsonRes.skippedInvalid);
        } finally {
            db.bulkRemoveBookmarks(cleanupUrls);
        }
    }

    @Test
    public void playerSpeedAndAsyncExternalSubtitleDelayWorkWithLocalFixture() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        File wav = new File(ctx.getCacheDir(), "test_tone_player.wav");
        File srt = new File(ctx.getCacheDir(), "test_subs_player.srt");
        writeSineWav(wav, 8000, 2);
        String srtBody = "1\n00:00:00,100 --> 00:00:01,000\nHello browserOS\n\n"
            + "2\n00:00:01,100 --> 00:00:01,900\nDelayed Cue\n\n";
        try (FileOutputStream fos = new FileOutputStream(srt)) {
            fos.write(srtBody.getBytes(StandardCharsets.UTF_8));
        }

        try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
            final AtomicReference<Player> playerRef = new AtomicReference<>();
            final AtomicReference<File> tempSubRef = new AtomicReference<>();
            scenario.onActivity(b -> {
                LinkedHashMap<String, String> src = new LinkedHashMap<>();
                src.put(Uri.fromFile(wav).toString(), "Test Tone");
                Player p = new Player(b, src, 0L);
                p.show();
                playerRef.set(p);

                // Verify extended speed range
                p.rate = 0.25f;
                p.applySpeed();
                Assert.assertEquals(0.25f, p.engine.getPlaybackParameters().speed, 0.01f);
                p.rate = 4.0f;
                p.applySpeed();
                Assert.assertEquals(4.0f, p.engine.getPlaybackParameters().speed, 0.01f);

                // Kick off async SRT load (must NOT read synchronously on UI thread)
                p.attachExternalSubtitle(Uri.fromFile(srt));
            });

            // Wait for background subtitle load
            long deadline = System.currentTimeMillis() + 8000L;
            boolean loaded = false;
            while (System.currentTimeMillis() < deadline) {
                AtomicBoolean ok = new AtomicBoolean(false);
                scenario.onActivity(b -> {
                    Player p = playerRef.get();
                    ok.set(p != null && p.hasExternalSubtitle);
                });
                if (ok.get()) { loaded = true; break; }
                Thread.sleep(50L);
            }
            Assert.assertTrue("external SRT loaded asynchronously", loaded);

            // Trigger +500ms subtitle delay shift asynchronously
            scenario.onActivity(b -> playerRef.get().applyDelayedSubtitle(500L));
            deadline = System.currentTimeMillis() + 8000L;
            boolean shifted = false;
            while (System.currentTimeMillis() < deadline) {
                AtomicBoolean ok = new AtomicBoolean(false);
                scenario.onActivity(b -> {
                    Player p = playerRef.get();
                    try {
                        java.lang.reflect.Field f = Player.class.getDeclaredField("tempDelayedSubFile");
                        f.setAccessible(true);
                        File tf = (File) f.get(p);
                        if (tf != null && tf.exists() && tf.length() > 0) {
                            tempSubRef.set(tf);
                            ok.set(true);
                        }
                    } catch (Exception ignored) {}
                });
                if (ok.get()) { shifted = true; break; }
                Thread.sleep(50L);
            }
            Assert.assertTrue("delayed temp SRT created asynchronously", shifted);
            File tf = tempSubRef.get();
            byte[] bytes = new byte[(int) tf.length()];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(tf)) {
                int read = fis.read(bytes);
                Assert.assertTrue(read > 0);
            }
            String shiftedContent = new String(bytes, StandardCharsets.UTF_8);
            Assert.assertTrue("cue shifted by +500ms: " + shiftedContent,
                shiftedContent.contains("00:00:00,600 --> 00:00:01,500"));

            // Trigger 4 more shifts to verify staleSubFiles stays bounded (<= 2)
            for (int step = 1; step <= 4; step++) {
                final long d = step * 500L;
                scenario.onActivity(b -> playerRef.get().applyDelayedSubtitle(d));
                Thread.sleep(250L);
            }
            scenario.onActivity(b -> {
                Player p = playerRef.get();
                try {
                    java.lang.reflect.Field f = Player.class.getDeclaredField("staleSubFiles");
                    f.setAccessible(true);
                    List<?> stale = (List<?>) f.get(p);
                    Assert.assertTrue("staleSubFiles bounded <= 2, got " + stale.size(), stale.size() <= 2);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                // Reset to 0ms re-prepares original subtitle source and clears spinner once ready.
                p.applyDelayedSubtitle(0L);
            });
            long resetDeadline = System.currentTimeMillis() + 8000L;
            boolean spinnerCleared = false;
            while (System.currentTimeMillis() < resetDeadline) {
                AtomicBoolean ok = new AtomicBoolean(false);
                scenario.onActivity(b -> {
                    Player p = playerRef.get();
                    ok.set(p != null && p.spinner.getVisibility() == android.view.View.GONE);
                });
                if (ok.get()) { spinnerCleared = true; break; }
                Thread.sleep(50L);
            }
            Assert.assertTrue("reset clears spinner once ExoPlayer re-prepares", spinnerCleared);

            // Capture latest temp file too and verify dismiss deletes it
            final AtomicReference<File> latestTempRef = new AtomicReference<>();
            scenario.onActivity(b -> {
                Player p = playerRef.get();
                try {
                    java.lang.reflect.Field f = Player.class.getDeclaredField("tempDelayedSubFile");
                    f.setAccessible(true);
                    latestTempRef.set((File) f.get(p));
                } catch (Exception ignored) {}
                p.dialog.dismiss();
            });
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            File latestTf = latestTempRef.get();
            long delDeadline = System.currentTimeMillis() + 3000L;
            while ((tf.exists() || (latestTf != null && latestTf.exists())) && System.currentTimeMillis() < delDeadline) {
                Thread.sleep(50L);
            }
            Assert.assertFalse("delayed temp SRT deleted on dismiss", tf.exists());
            if (latestTf != null) Assert.assertFalse("latest delayed temp SRT deleted on dismiss", latestTf.exists());
        } finally {
            wav.delete();
            srt.delete();
        }
    }

    @Test
    public void addressBarSwipeIgnoresDragBackAndToolbarOrderToggles() {
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences bp = ctx.getSharedPreferences("devos_browser_prefs", Context.MODE_PRIVATE);
        boolean origOrder = bp.getBoolean("toolbar_classic_order", false);
        try {
            bp.edit().putBoolean("toolbar_classic_order", false).commit();
            try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
                scenario.onActivity(b -> {
                    Assert.assertEquals("default center button is Menu",
                        b.t("Menu", "मेन्यू"), String.valueOf(b.bottom.getChildAt(2).getContentDescription()));
                    Assert.assertEquals("default end button is Home",
                        b.t("Home", "होम"), String.valueOf(b.bottom.getChildAt(4).getContentDescription()));
                    b.openInternal("https://one.example.org/", true, null);
                    WebView t1 = b.current;
                    b.home();
                    b.openInternal("https://two.example.org/", true, null);
                    WebView t2 = b.current;
                    Assert.assertSame(t2, b.current);
                    b.address.clearFocus();

                    long downTime = android.os.SystemClock.uptimeMillis();
                    android.view.MotionEvent down = android.view.MotionEvent.obtain(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, 200f, 40f, 0);
                    android.view.MotionEvent moveOut = android.view.MotionEvent.obtain(downTime, downTime + 20, android.view.MotionEvent.ACTION_MOVE, 420f, 40f, 0);
                    android.view.MotionEvent moveBack = android.view.MotionEvent.obtain(downTime, downTime + 40, android.view.MotionEvent.ACTION_MOVE, 205f, 40f, 0);
                    android.view.MotionEvent upBack = android.view.MotionEvent.obtain(downTime, downTime + 60, android.view.MotionEvent.ACTION_UP, 205f, 40f, 0);
                    b.address.dispatchTouchEvent(down);
                    b.address.dispatchTouchEvent(moveOut);
                    b.address.dispatchTouchEvent(moveBack);
                    b.address.dispatchTouchEvent(upBack);
                    Assert.assertSame("drag-and-return must not switch tabs", t2, b.current);
                    down.recycle(); moveOut.recycle(); moveBack.recycle(); upBack.recycle();

                    long down2 = android.os.SystemClock.uptimeMillis();
                    android.view.MotionEvent d2 = android.view.MotionEvent.obtain(down2, down2, android.view.MotionEvent.ACTION_DOWN, 400f, 40f, 0);
                    android.view.MotionEvent m2 = android.view.MotionEvent.obtain(down2, down2 + 30, android.view.MotionEvent.ACTION_MOVE, 120f, 40f, 0);
                    android.view.MotionEvent u2 = android.view.MotionEvent.obtain(down2, down2 + 60, android.view.MotionEvent.ACTION_UP, 120f, 40f, 0);
                    b.address.dispatchTouchEvent(d2);
                    b.address.dispatchTouchEvent(m2);
                    b.address.dispatchTouchEvent(u2);
                    Assert.assertSame("horizontal swipe switches to next tab", t1, b.current);
                    Assert.assertFalse("horizontal swipe must not focus address bar", b.address.hasFocus());
                    d2.recycle(); m2.recycle(); u2.recycle();
                });
            }
            bp.edit().putBoolean("toolbar_classic_order", true).commit();
            try (ActivityScenario<Browser> scenario = ActivityScenario.launch(Browser.class)) {
                scenario.onActivity(b -> {
                    Assert.assertEquals("classic center button is Home",
                        b.t("Home", "होम"), String.valueOf(b.bottom.getChildAt(2).getContentDescription()));
                    Assert.assertEquals("classic end button is Menu",
                        b.t("Menu", "मेन्यू"), String.valueOf(b.bottom.getChildAt(4).getContentDescription()));
                });
            }
        } finally {
            bp.edit().putBoolean("toolbar_classic_order", origOrder).commit();
        }
    }

    private static void writeSineWav(File file, int sampleRate, int seconds) throws Exception {
        int numSamples = sampleRate * seconds;
        int dataBytes = numSamples * 2;
        ByteBuffer hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        hdr.putInt(36 + dataBytes);
        hdr.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        hdr.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        hdr.putInt(16);
        hdr.putShort((short) 1);
        hdr.putShort((short) 1);
        hdr.putInt(sampleRate);
        hdr.putInt(sampleRate * 2);
        hdr.putShort((short) 2);
        hdr.putShort((short) 16);
        hdr.put("data".getBytes(StandardCharsets.US_ASCII));
        hdr.putInt(dataBytes);
        ByteBuffer pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < numSamples; i++) {
            short val = (short) (Math.sin(2.0 * Math.PI * 440.0 * i / sampleRate) * 4000);
            pcm.putShort(val);
        }
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(hdr.array());
            fos.write(pcm.array());
        }
    }

    private static final class FakePermReq extends PermissionRequest {
        private final Uri origin;
        private final String[] resources;
        final AtomicBoolean granted = new AtomicBoolean(false);
        final AtomicBoolean denied = new AtomicBoolean(false);

        FakePermReq(String origin, String[] resources) {
            this.origin = Uri.parse(origin);
            this.resources = resources;
        }

        @Override public Uri getOrigin() { return origin; }
        @Override public String[] getResources() { return resources; }
        @Override public void grant(String[] resources) { granted.set(true); }
        @Override public void deny() { denied.set(true); }
    }
}
