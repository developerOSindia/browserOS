package in.devos.browser.extensions.compatibility;

import in.devos.browser.extensions.api.ExtensionManifest;
import java.util.*;

/**
 * Honest compatibility checker for browserOS v1, WebExtensions MV2, and MV3 manifests.
 * Never claims compatibility for unsupported JS background scripts or service workers.
 */
public final class ExtensionCompatibilityChecker {
    public enum Level {
        FULL,
        PARTIAL,
        UNSUPPORTED
    }

    public static final class Report {
        public final Level level;
        public final String format;
        public final List<String> warnings;
        public final List<String> unsupported;

        public Report(Level level, String format, List<String> warnings, List<String> unsupported) {
            this.level = level;
            this.format = format;
            this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
            this.unsupported = Collections.unmodifiableList(new ArrayList<>(unsupported));
        }
    }

    private ExtensionCompatibilityChecker() {}

    public static Report check(ExtensionManifest manifest) {
        List<String> warnings = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        if (manifest.manifestVersion == 1) {
            if (manifest.hasUnsupportedScripts) {
                unsupported.add("Executable content_scripts / background scripts are disabled in declarative v1");
                return new Report(Level.PARTIAL, "browserOS v1", warnings, unsupported);
            }
            return new Report(Level.FULL, "browserOS v1 (declarative)", warnings, unsupported);
        }
        String fmt = manifest.manifestVersion == 2 ? "WebExtensions MV2" : "WebExtensions MV3";
        if (manifest.hasUnsupportedScripts) {
            unsupported.add("JavaScript background pages / service workers and arbitrary content_scripts are unsupported in WebView");
        }
        for (String perm : manifest.permissions) {
            if (perm.equals("webRequestBlocking") || perm.equals("cookies") ||
                perm.equals("nativeMessaging") || perm.equals("debugger") || perm.equals("proxy")) {
                unsupported.add("Unsupported permission: " + perm);
            } else if (perm.equals("contextMenus") || perm.equals("alarms") || perm.equals("scripting")) {
                warnings.add("API not yet implemented: chrome." + perm);
            }
        }
        Level level = unsupported.isEmpty() ? Level.PARTIAL : Level.UNSUPPORTED;
        return new Report(level, fmt, warnings, unsupported);
    }
}
