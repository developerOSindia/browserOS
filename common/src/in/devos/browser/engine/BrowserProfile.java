package in.devos.browser.engine;

import java.util.*;

/**
 * Represents browser profiles (Personal, Work, Research, Guest, Private).
 * Explicitly discloses Android WebView's single-process cookie-jar limitation so
 * logical separation is never misrepresented as full storage isolation.
 */
public final class BrowserProfile {

    public enum IsolationLevel {
        PROCESS_ISOLATED,
        LOGICAL_ONLY
    }

    public final String id;
    public final String displayName;
    public final IsolationLevel isolationLevel;
    public final boolean persistHistory;
    public final boolean allowExtensions;
    public final String preferredAiRoute;

    public BrowserProfile(String id, String displayName, IsolationLevel isolationLevel,
                          boolean persistHistory, boolean allowExtensions, String preferredAiRoute) {
        this.id = id;
        this.displayName = displayName;
        this.isolationLevel = isolationLevel;
        this.persistHistory = persistHistory;
        this.allowExtensions = allowExtensions;
        this.preferredAiRoute = preferredAiRoute == null ? "auto" : preferredAiRoute;
    }

    public String isolationDisclosure() {
        return isolationLevel == IsolationLevel.PROCESS_ISOLATED
                ? "Runs in isolated :private process with separate WebView suffix and FLAG_SECURE."
                : "Logical workspace separation (bookmarks, tabs, AI scope). Android WebView shares cookies across non-private profiles.";
    }

    public static List<BrowserProfile> defaults() {
        return Arrays.asList(
                new BrowserProfile("personal", "Personal", IsolationLevel.LOGICAL_ONLY, true, true, "auto"),
                new BrowserProfile("work", "Work", IsolationLevel.LOGICAL_ONLY, true, true, "cloud"),
                new BrowserProfile("research", "Research", IsolationLevel.LOGICAL_ONLY, true, true, "local"),
                new BrowserProfile("guest", "Guest", IsolationLevel.LOGICAL_ONLY, false, false, "offline"),
                new BrowserProfile("private", "Private", IsolationLevel.PROCESS_ISOLATED, false, false, "offline")
        );
    }
}
