package in.devos.browser.ui;

import in.devos.browser.agent.AgentCancellationToken;
import in.devos.browser.agent.PageObservation;
import in.devos.browser.agent.ToolResult;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Bridge contract between Browser WebView/tab state and the Jetpack Compose Agent runtime.
 *
 * Security note: Android System WebView does not expose a socket-factory hook for Chromium's
 * internal DNS resolution. Therefore WebView navigations enforce URL/DNS pre-checks and
 * redirect/scope checks in shouldOverrideUrlLoading, NOT connection-level DNS-rebinding pinning.
 */
public final class AgentScreen {
    public interface Bridge {
        String currentUrl();
        String currentTitle();
        default boolean isLoading() { return false; }
        default boolean canGoBack() { return false; }
        default boolean canGoForward() { return false; }
        default String lastObservationId() { return ""; }
        default String lastObservationUrl() { return ""; }
        default String searchUrlFor(String query) { return ""; }

        List<String> listTabs();
        String readPageTextBlocking();
        default String observeDomBlocking() { return ""; }
        default PageObservation observePageBlocking() { return null; }
        default void scrollPage(String direction) {}
        default void goBack() {}
        default void switchTab(int index) {}
        default void openNewTab(String url) { openUrl(url); }

        default ToolResult waitForPageReadyBlocking(String expectedUrl, long timeoutMs, AgentCancellationToken token) {
            return waitForPageReadyBlocking(expectedUrl, false, Collections.emptySet(), "", timeoutMs, token);
        }
        default ToolResult waitForPageReadyBlocking(String expectedUrl, Set<String> allowedDomains,
                                                    long timeoutMs, AgentCancellationToken token) {
            return waitForPageReadyBlocking(expectedUrl, allowedDomains != null, allowedDomains, "", timeoutMs, token);
        }
        default ToolResult waitForPageReadyBlocking(String expectedUrl, boolean restrictDomains, Set<String> allowedDomains,
                                                    String exactApprovedUrl, long timeoutMs, AgentCancellationToken token) {
            return ToolResult.ok("Page ready");
        }

        default ToolResult searchWebBlocking(String query, boolean restrictDomains, Set<String> allowedDomains,
                                             String exactApprovedUrl, long timeoutMs, AgentCancellationToken token) {
            searchWeb(query);
            return waitForPageReadyBlocking(searchUrlFor(query), restrictDomains, allowedDomains, exactApprovedUrl, timeoutMs, token);
        }

        default ToolResult openUrlBlocking(String url, long timeoutMs, AgentCancellationToken token) {
            return openUrlBlocking(url, false, Collections.emptySet(), "", timeoutMs, token);
        }
        default ToolResult openUrlBlocking(String url, Set<String> allowedDomains,
                                           long timeoutMs, AgentCancellationToken token) {
            return openUrlBlocking(url, allowedDomains != null, allowedDomains, "", timeoutMs, token);
        }
        default ToolResult openUrlBlocking(String url, boolean restrictDomains, Set<String> allowedDomains,
                                           String exactApprovedUrl, long timeoutMs, AgentCancellationToken token) {
            openUrl(url);
            return waitForPageReadyBlocking(url, restrictDomains, allowedDomains, exactApprovedUrl, timeoutMs, token);
        }

        default ToolResult openNewTabBlocking(String url, long timeoutMs, AgentCancellationToken token) {
            return openNewTabBlocking(url, false, Collections.emptySet(), "", timeoutMs, token);
        }
        default ToolResult openNewTabBlocking(String url, Set<String> allowedDomains,
                                              long timeoutMs, AgentCancellationToken token) {
            return openNewTabBlocking(url, allowedDomains != null, allowedDomains, "", timeoutMs, token);
        }
        default ToolResult openNewTabBlocking(String url, boolean restrictDomains, Set<String> allowedDomains,
                                              String exactApprovedUrl, long timeoutMs, AgentCancellationToken token) {
            openNewTab(url);
            return waitForPageReadyBlocking(url, restrictDomains, allowedDomains, exactApprovedUrl, timeoutMs, token);
        }

        default ToolResult goBackBlocking(long timeoutMs, AgentCancellationToken token) {
            return goBackBlocking(false, Collections.emptySet(), "", timeoutMs, token);
        }
        default ToolResult goBackBlocking(Set<String> allowedDomains, long timeoutMs, AgentCancellationToken token) {
            return goBackBlocking(allowedDomains != null, allowedDomains, "", timeoutMs, token);
        }
        default ToolResult goBackBlocking(boolean restrictDomains, Set<String> allowedDomains,
                                          String exactApprovedUrl, long timeoutMs, AgentCancellationToken token) {
            goBack();
            return waitForPageReadyBlocking("", restrictDomains, allowedDomains, exactApprovedUrl, timeoutMs, token);
        }

        default String clickElementBlocking(int id) { return "Element click unavailable."; }
        default ToolResult clickElementBoundBlocking(int id, String expectedObsId, String expectedUrl) {
            String msg = clickElementBlocking(id);
            return msg.startsWith("Clicked ") ? ToolResult.ok(msg) : ToolResult.error(msg, false);
        }
        default String extractLinksBlocking() { return ""; }
        default String extractTableBlocking() { return ""; }
        default String fillVisibleFieldBlocking(String field, String value) {
            return "Form filling unavailable on this page.";
        }
        default ToolResult fillVisibleFieldBoundBlocking(String field, String value, String expectedUrl) {
            String msg = fillVisibleFieldBlocking(field, value);
            return msg.startsWith("Filled field:") ? ToolResult.ok(msg) : ToolResult.error(msg, false);
        }

        void openUrl(String url);
        void searchWeb(String query);
        void requestDownload(String url);
    }

    private AgentScreen() {}
}
