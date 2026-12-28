package in.devos.browser.extensions.sandbox;

import in.devos.browser.privacy.PrivacyEngine;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java sandbox guards for declarative browserOS extensions:
 * - Relative path traversal rejection
 * - HTTPS-only match pattern validation & URL matching
 * - CSS stylesheet sanitization (blocks @import, javascript:, expression(), </style>)
 */
public final class ExtensionSandbox {
    public static final int MAX_CSS_BYTES = 128 * 1024;
    private static final Pattern UNSAFE_CSS = Pattern.compile(
        "(?is)(@import\\b|javascript\\s*:|vbscript\\s*:|expression\\s*\\(|-moz-binding\\s*:|behavior\\s*:|<\\s*/?\\s*style|<\\s*script|(?:-webkit-)?image-set\\s*\\(|url\\s*\\(\\s*['\"]?\\s*(?!data:image/(?:png|svg\\+xml|webp)))"
    );

    private ExtensionSandbox() {}

    public static boolean isSafeRelativePath(String path) {
        if (path == null || path.isEmpty() || path.length() > 160) return false;
        if (path.startsWith("/") || path.startsWith("\\") || path.contains("\\")) return false;
        if (path.indexOf('\0') >= 0 || path.contains(":")) return false;
        String[] segments = path.split("/", -1);
        for (String seg : segments) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) return false;
        }
        return true;
    }

    /**
     * Supports only HTTPS match patterns:
     *   https://star/star
     *   https://example.com/path*
     *   https://*.example.com/*
     * Rejects http://, file://, javascript:, data:, chrome://, and malformed patterns.
     */
    public static boolean isValidMatchPattern(String pattern) {
        if (pattern == null || !pattern.startsWith("https://")) return false;
        String rest = pattern.substring("https://".length());
        int slash = rest.indexOf('/');
        if (slash <= 0) return false;
        String host = rest.substring(0, slash).toLowerCase(Locale.ROOT);
        if (host.equals("*")) return true;
        if (host.startsWith("*.")) {
            String base = host.substring(2);
            return !base.isEmpty() && !base.contains("*") && base.matches("^[a-z0-9][a-z0-9.-]*\\.[a-z]{2,}$");
        }
        return !host.contains("*") && host.matches("^[a-z0-9][a-z0-9.-]*\\.[a-z]{2,}$");
    }

    public static boolean matchesUrl(String pattern, String url) {
        if (!isValidMatchPattern(pattern) || url == null || !url.startsWith("https://")) return false;
        if (!PrivacyEngine.isPublicHttpsUrl(url)) return false;
        String patRest = pattern.substring("https://".length());
        int pSlash = patRest.indexOf('/');
        String patHost = patRest.substring(0, pSlash).toLowerCase(Locale.ROOT);
        String patPath = patRest.substring(pSlash);

        String urlHost = PrivacyEngine.hostOf(url);
        if (urlHost.isEmpty()) return false;
        boolean hostOk;
        if (patHost.equals("*")) {
            hostOk = true;
        } else if (patHost.startsWith("*.")) {
            String base = patHost.substring(2);
            hostOk = urlHost.equals(base) || urlHost.endsWith("." + base);
        } else {
            hostOk = urlHost.equals(patHost);
        }
        if (!hostOk) return false;

        int uSchemeEnd = "https://".length();
        int uSlash = url.indexOf('/', uSchemeEnd);
        String urlPath = uSlash < 0 ? "/" : url.substring(uSlash);
        int q = urlPath.indexOf('?');
        if (q >= 0) urlPath = urlPath.substring(0, q);
        int h = urlPath.indexOf('#');
        if (h >= 0) urlPath = urlPath.substring(0, h);

        if (patPath.equals("/*") || patPath.equals("*")) return true;
        String regex = Pattern.quote(patPath).replace("*", "\\E.*\\Q");
        return urlPath.matches("^" + regex + "$");
    }

    public static String sanitizeCss(String css) {
        if (css == null) throw new IllegalArgumentException("CSS is null");
        if (css.length() > MAX_CSS_BYTES) throw new IllegalArgumentException("CSS exceeds 128 KB limit");
        if (css.indexOf('\0') >= 0) throw new IllegalArgumentException("CSS contains null byte");
        if (css.indexOf('\\') >= 0) throw new IllegalArgumentException("CSS backslash escapes are disallowed");
        if (UNSAFE_CSS.matcher(css).find()) {
            throw new IllegalArgumentException("CSS contains disallowed construct (@import, javascript:, external url(), or script/style tag)");
        }
        return css.trim();
    }
}
