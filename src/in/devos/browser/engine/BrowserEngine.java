package in.devos.browser.engine;

import java.util.List;

/**
 * Abstraction layer for browser engines (current Android System WebView vs
 * future evaluated GeckoView or Chromium builds). Does not replace WebView
 * without explicit owner approval.
 */
public interface BrowserEngine {

    enum EngineType { ANDROID_WEBVIEW, GECKOVIEW_POC, CHROMIUM_FUTURE }

    EngineType engineType();
    String engineVersion();
    boolean supportsProcessIsolatedProfiles();
    boolean supportsFullWebExtensions();
    void loadUrl(String url);
    void goBack();
    void goForward();
    void reload();
    void stopLoading();
    String currentUrl();
    String currentTitle();
    List<String> openTabUrls();
    void evaluateSafeScript(String script);
}
