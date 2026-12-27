package in.devos.browser.extensions.api;

import java.util.*;

/**
 * Honest registry of browserOS native and WebExtensions API support levels.
 * Never reports fake support for unimplemented Chrome/Firefox APIs.
 */
public final class ExtensionApiRegistry {
    public enum Support {
        SUPPORTED,
        PARTIAL,
        UNSUPPORTED
    }

    public static final class ApiEntry {
        public final String name;
        public final Support status;
        public final String notes;

        public ApiEntry(String name, Support status, String notes) {
            this.name = name;
            this.status = status;
            this.notes = notes;
        }
    }

    public static final List<ApiEntry> APIS = Collections.unmodifiableList(Arrays.asList(
        new ApiEntry("manifest_version: 1 (browserOS declarative)", Support.SUPPORTED, "Native styles, filter rules, permissions, native tool declarations"),
        new ApiEntry("manifest_version: 2 (WebExtensions)", Support.PARTIAL, "Manifest parsing & compatibility report only; JS background pages unsupported"),
        new ApiEntry("manifest_version: 3 (WebExtensions)", Support.PARTIAL, "Manifest parsing & compatibility report only; service workers unsupported"),
        new ApiEntry("content_styles (CSS injection)", Support.SUPPORTED, "Sanitized CSS injected into matching HTTPS pages"),
        new ApiEntry("declarativeNetRequest (domain rules)", Support.PARTIAL, "Static domain-level blocking rules supported; regex/redirect rules unsupported"),
        new ApiEntry("chrome.storage.local", Support.PARTIAL, "Isolated per-extension key/value store via native ExtensionStorage"),
        new ApiEntry("chrome.runtime", Support.PARTIAL, "Scoped internal message bus for native extensions; no JS background runtime"),
        new ApiEntry("chrome.tabs", Support.PARTIAL, "Active tab metadata when activeTab is granted"),
        new ApiEntry("chrome.action", Support.PARTIAL, "Toolbar shortcut metadata in Extensions menu"),
        new ApiEntry("chrome.bookmarks", Support.PARTIAL, "Native bookmark access gated by permission"),
        new ApiEntry("chrome.downloads", Support.PARTIAL, "Download status & approval-gated requests"),
        new ApiEntry("chrome.notifications", Support.PARTIAL, "In-app status notices"),
        new ApiEntry("chrome.contextMenus", Support.UNSUPPORTED, "Requires WebView custom menu integration"),
        new ApiEntry("chrome.scripting", Support.UNSUPPORTED, "Arbitrary third-party JS injection intentionally disabled in WebView"),
        new ApiEntry("chrome.alarms", Support.UNSUPPORTED, "WorkManager scheduler pending")
    ));

    public static Support statusOf(String apiName) {
        for (ApiEntry e : APIS) {
            if (e.name.equalsIgnoreCase(apiName) || e.name.toLowerCase(Locale.ROOT).startsWith(apiName.toLowerCase(Locale.ROOT))) {
                return e.status;
            }
        }
        return Support.UNSUPPORTED;
    }
}
