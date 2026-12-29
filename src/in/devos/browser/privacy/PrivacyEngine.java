package in.devos.browser.privacy;

import java.net.InetAddress;
import java.net.URI;
import java.util.*;

/**
 * Pure-Java privacy and URL security utilities (safe for JVM unit tests).
 * Complements in.devos.browser.Policy without altering its existing behavior.
 */
public final class PrivacyEngine {
    private static final Set<String> TRACKING_PARAMS = new HashSet<>(Arrays.asList(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid",
        "ttclid", "li_fat_id", "srsltid", "mc_cid", "mc_eid", "igshid", "igsh", "si",
        "ref_src", "ref_url", "mkt_tok", "oly_anon_id", "oly_enc_id", "vero_id",
        "_hsenc", "_hsmi", "hsctatracking", "rb_clickid", "s_kwcid", "spm", "scm"
    ));

    private static final String[] TRACKING_PREFIXES = {
        "utm_", "pk_", "mtm_", "hsa_"
    };

    private PrivacyEngine() {}

    /**
     * Strips well-known advertising/tracking query parameters from an HTTP/HTTPS URL.
     * Preserves all non-tracking parameters, path, scheme, and fragment.
     */
    public static String stripTrackingParams(String raw) {
        if (raw == null || raw.isEmpty()) return raw;
        try {
            URI uri = URI.create(raw);
            String query = uri.getRawQuery();
            if (query == null || query.isEmpty()) return raw;
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http"))) {
                return raw;
            }
            String[] parts = query.split("&");
            List<String> kept = new ArrayList<>(parts.length);
            boolean changed = false;
            for (String part : parts) {
                if (part.isEmpty()) continue;
                int eq = part.indexOf('=');
                String key = (eq >= 0 ? part.substring(0, eq) : part).toLowerCase(Locale.ROOT);
                if (isTrackingParam(key)) {
                    changed = true;
                } else {
                    kept.add(part);
                }
            }
            if (!changed) return raw;
            StringBuilder out = new StringBuilder();
            out.append(scheme).append("://").append(uri.getRawAuthority());
            String path = uri.getRawPath();
            out.append(path == null ? "" : path);
            if (!kept.isEmpty()) {
                out.append('?').append(String.join("&", kept));
            }
            String fragment = uri.getRawFragment();
            if (fragment != null) {
                out.append('#').append(fragment);
            }
            return out.toString();
        } catch (IllegalArgumentException e) {
            return raw;
        }
    }

    public static boolean isTrackingParam(String keyLower) {
        if (TRACKING_PARAMS.contains(keyLower)) return true;
        for (String prefix : TRACKING_PREFIXES) {
            if (keyLower.startsWith(prefix)) return true;
        }
        return false;
    }

    /**
     * Strict SSRF check for agent-initiated remote fetches.
     * Allows only public https:// URLs with no userinfo and non-local hosts.
     */
    public static boolean isPublicHttpsUrl(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        try {
            URI u = URI.create(raw.trim());
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (u.getRawUserInfo() != null) return false;
            String auth = u.getRawAuthority();
            if (auth == null || auth.isEmpty() || auth.endsWith(":")) return false;
            int port = u.getPort();
            if (port != -1 && (port < 1 || port > 65535)) return false;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return false;
            return !isPrivateOrLocalHost(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static boolean isPrivateOrLocalHost(String host) {
        if (host == null) return true;
        String h = host.toLowerCase(Locale.ROOT).trim();
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if (h.isEmpty() || h.startsWith(".") || h.endsWith(".") || h.contains("..")) {
            return true;
        }
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") ||
            h.endsWith(".internal") || h.equals("0.0.0.0") || h.equals("::1") ||
            h.startsWith("0.") || h.equals("127.0.0.1") || h.startsWith("127.") ||
            h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("169.254.") ||
            h.equals("metadata.google.internal") || h.endsWith(".nip.io") ||
            h.endsWith(".sslip.io") || h.equals("localtest.me") || h.endsWith(".localtest.me")) {
            return true;
        }
        // Reject non-canonical numeric/hex/octal IPv4 forms (e.g. 2130706433, 0x7f000001, 127.1, 0177.0.0.1, 1.010.0.1)
        if (h.matches("^(0x[0-9a-f]+|\\d+)$") || h.matches("^\\d{1,3}(\\.\\d{1,3}){1,2}$")
            || h.matches(".*\\.0\\d+.*") || h.matches("^0\\d+\\..*") || h.matches("^0x[0-9a-f]+\\..*")) {
            return true;
        }
        if (h.matches("^100\\.(6[4-9]|[7-9][0-9]|1[0-1][0-9]|12[0-7])\\..*")) return true;
        if (h.matches("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")) return true;
        if (h.matches("^fe80:.*") || h.matches("^fc[0-9a-f]{2}:.*") || h.matches("^fd[0-9a-f]{2}:.*")) return true;
        try {
            if (h.matches("^\\d{1,3}(\\.\\d{1,3}){3}$") || h.contains(":")) {
                InetAddress addr = InetAddress.getByName(h);
                String canonical = addr.getHostAddress();
                if (canonical != null && canonical.matches("^100\\.(6[4-9]|[7-9][0-9]|1[0-1][0-9]|12[0-7])\\..*")) {
                    return true;
                }
                if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() ||
                    addr.isLinkLocalAddress() || addr.isSiteLocalAddress() ||
                    addr.isMulticastAddress()) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            return true;
        }
        return false;
    }

    /**
     * Validates a custom search engine URL template.
     */
    public static boolean isValidSearchTemplate(String template) {
        if (template == null || !template.contains("{query}")) return false;
        String sample = template.replace("{query}", "test");
        return isPublicHttpsUrl(sample);
    }

    /**
     * Extracts normalized lowercase host from a URL, or empty string if invalid.
     */
    public static String hostOf(String raw) {
        if (raw == null) return "";
        try {
            URI u = URI.create(raw.trim());
            if (u.getRawUserInfo() != null) return "";
            String h = u.getHost();
            if (h == null || h.isEmpty()) return "";
            String lower = h.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".")) {
                lower = lower.substring(0, lower.length() - 1);
            }
            if (lower.isEmpty() || lower.endsWith(".") || lower.contains("..")) return "";
            return lower;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /**
     * Built-in privacy-respecting search engine presets.
     */
    public static final String[][] SEARCH_ENGINES = {
        {"DuckDuckGo", "https://duckduckgo.com/?q={query}"},
        {"Brave Search", "https://search.brave.com/search?q={query}"},
        {"Startpage", "https://www.startpage.com/sp/search?query={query}"},
        {"Wikipedia (EN)", "https://en.wikipedia.org/wiki/Special:Search?search={query}"},
        {"Wikipedia (HI)", "https://hi.wikipedia.org/wiki/Special:Search?search={query}"},
        {"Google", "https://www.google.com/search?q={query}"}
    };
}
