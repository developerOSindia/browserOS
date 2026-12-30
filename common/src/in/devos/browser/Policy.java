package in.devos.browser;

import in.devos.browser.privacy.FilterSubscriptionManager;
import java.net.URI;
import java.util.Locale;

public final class Policy {
    static final String[] BLOCKED = {
        "doubleclick.net", "googlesyndication.com", "google-analytics.com",
        "googletagmanager.com", "googleadservices.com", "adservice.google.com",
        "connect.facebook.net", "appsflyer.com", "scorecardresearch.com",
        "hotjar.com", "clarity.ms", "mixpanel.com", "taboola.com", "outbrain.com",
        "adsrvr.org", "criteo.com", "criteo.net", "segment.io", "adnxs.com",
        // Common popup, popunder, redirect & push-spam ad networks
        "popads.net", "popcash.net", "propellerads.com", "adsterra.com",
        "exoclick.com", "juicyads.com", "clickadu.com", "hilltopads.com",
        "monetag.com", "mgid.com", "revcontent.com", "zergnet.com",
        "bidvertiser.com", "adcash.com", "ero-advertising.com",
        "trafficjunky.net", "pushground.com", "richads.com", "galaksion.com",
        "onclkds.com", "highperformanceformat.com", "effectivegatecpm.com",
        "profitabledisplaynetwork.com", "plugrush.com"
    };

    private static volatile java.util.Set<String> domains;
    private static final java.util.Set<String> userBlocked = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static final FilterSubscriptionManager SUBSCRIPTIONS = new FilterSubscriptionManager();

    public static FilterSubscriptionManager subscriptions() {
        return SUBSCRIPTIONS;
    }

    public static boolean isValidBlockDomain(String domain) {
        if (domain == null) return false;
        String clean = domain.trim().toLowerCase(Locale.ROOT);
        while (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1);
        return clean.matches("^[a-z0-9][a-z0-9.-]*\\.[a-z]{2,}$") && !clean.contains("..");
    }

    public static void addUserBlockDomain(String domain) {
        if (domain == null) return;
        String clean = domain.trim().toLowerCase(Locale.ROOT);
        while (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1);
        if (isValidBlockDomain(clean)) userBlocked.add(clean);
    }

    public static void removeUserBlockDomain(String domain) {
        if (domain == null) return;
        String clean = domain.trim().toLowerCase(Locale.ROOT);
        while (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1);
        userBlocked.remove(clean);
    }

    public static void clearUserBlockDomains() {
        userBlocked.clear();
    }

    public static java.util.Set<String> userBlockDomains() {
        synchronized (userBlocked) {
            return new java.util.HashSet<>(userBlocked);
        }
    }

    static synchronized void load(java.io.InputStream stream) throws java.io.IOException {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(stream))) {
            if (domains != null) return;
            java.util.HashSet<String> rules = new java.util.HashSet<>(131072);
            for (String line; (line = reader.readLine()) != null;)
                if (!line.isEmpty() && !line.startsWith("#")) rules.add(line.trim());
            domains = rules;
        }
    }

    static boolean blocked(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        int end = h.length();
        while (end > 0 && h.charAt(end - 1) == '.') end--;
        if (end == 0) return false;
        if (end < h.length()) h = h.substring(0, end);
        for (String domain : BLOCKED)
            if (h.equals(domain) || h.endsWith("." + domain)) return true;
        synchronized (userBlocked) {
            if (!userBlocked.isEmpty()) {
                String check = h;
                while (true) {
                    if (userBlocked.contains(check)) return true;
                    int dot = check.indexOf('.');
                    if (dot == -1) break;
                    check = check.substring(dot + 1);
                }
            }
        }
        if (SUBSCRIPTIONS.isBlockedDomain(h)) return true;
        if (domains != null) {
            while (true) {
                if (domains.contains(h)) return true;
                int dot = h.indexOf('.');
                if (dot == -1) break;
                h = h.substring(dot+1);
            }
        }
        return false;
    }

    public static boolean blockedForSite(String targetHost, String pageHost) {
        FilterSubscriptionManager.ProtectionLevel level = SUBSCRIPTIONS.getSiteProtection(pageHost);
        if (level == FilterSubscriptionManager.ProtectionLevel.OFF) return false;
        return blocked(targetHost);
    }

    public static boolean isStrictForSite(String pageHost) {
        return SUBSCRIPTIONS.getSiteProtection(pageHost) == FilterSubscriptionManager.ProtectionLevel.STRICT;
    }

    static String secure(String raw) {
        try {
            URI u = URI.create(raw);
            if (u.getHost() == null || u.getRawUserInfo() != null) return null;
            if ("https".equalsIgnoreCase(u.getScheme())) return raw;
            if ("http".equalsIgnoreCase(u.getScheme())) return "https" + raw.substring(4);
        } catch (IllegalArgumentException ignored) {}
        return null;
    }
}

