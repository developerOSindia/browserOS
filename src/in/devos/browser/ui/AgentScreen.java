package in.devos.browser.ui;

import java.util.List;

/**
 * Bridge contract between Browser WebView/tab state and the Jetpack Compose Agent workspace.
 */
public final class AgentScreen {
    public interface Bridge {
        String currentUrl();
        String currentTitle();
        List<String> listTabs();
        String readPageTextBlocking();
        default String extractLinksBlocking() { return ""; }
        default String extractTableBlocking() { return ""; }
        default String fillVisibleFieldBlocking(String field, String value) {
            return "Form filling unavailable on this page.";
        }
        void openUrl(String url);
        void searchWeb(String query);
        void requestDownload(String url);
    }

    private AgentScreen() {}
}
