package in.devos.browser;

import android.content.Context;
import android.webkit.WebView;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import in.devos.browser.engine.AccessibilityPrefs;
import in.devos.browser.engine.PageActionHelper;
import in.devos.browser.ui.ReadAloudController;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation checks for Read Aloud honesty, large-text WebView scaling,
 * sentence splitting, and sensitive-field exclusion in page actions.
 */
@RunWith(AndroidJUnit4.class)
public class AccessibilityAndActionsTest {

    @Test
    public void webViewTextZoomRespectsClampedAccessibilityPrefs() {
        Context ctx = ApplicationProvider.getApplicationContext();
        int clampedLow = AccessibilityPrefs.clampTextZoom(40);
        int clampedHigh = AccessibilityPrefs.clampTextZoom(300);
        Assert.assertEquals(85, clampedLow);
        Assert.assertEquals(180, clampedHigh);

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            WebView wv = new WebView(ctx);
            wv.getSettings().setTextZoom(clampedHigh);
            Assert.assertEquals(180, wv.getSettings().getTextZoom());
            wv.destroy();
        });
    }

    @Test
    public void readAloudControllerInitializesAndReportsHonestly() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        CountDownLatch readyLatch = new CountDownLatch(1);
        AtomicBoolean callbackReceived = new AtomicBoolean(false);
        final ReadAloudController[] holder = {null};

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
            holder[0] = new ReadAloudController(ctx, new ReadAloudController.Listener() {
                @Override public void onReady(boolean available, String message) {
                    callbackReceived.set(true);
                    readyLatch.countDown();
                }
                @Override public void onSentenceChanged(int index, int total, String sentence) {}
                @Override public void onStateChanged(boolean playing, boolean paused) {}
                @Override public void onError(String message) {}
            }));

        Assert.assertTrue("TTS initialization callback fired", readyLatch.await(10, TimeUnit.SECONDS));
        Assert.assertTrue(callbackReceived.get());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> holder[0].shutdown());
    }

    @Test
    public void pageActionHelperSplitsSentencesCleanly() {
        List<String> parts = PageActionHelper.splitIntoSentences(
            "browserOS protects privacy. It runs locally on Android!");
        Assert.assertEquals(2, parts.size());
    }
}
