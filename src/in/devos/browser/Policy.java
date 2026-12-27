package in.devos.browser;

import java.net.URI;
import java.util.Locale;

final class Policy {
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
    static synchronized void load(java.io.InputStream stream) throws java.io.IOException {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(stream))) {
            if (domains != null) return;
            java.util.HashSet<String> rules = new java.util.HashSet<>();
            for (String line; (line = reader.readLine()) != null;)
                if (!line.isEmpty() && !line.startsWith("#")) rules.add(line.trim());
            domains = rules;
        }
    }

    static boolean blocked(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
        for (String domain : BLOCKED)
            if (h.equals(domain) || h.endsWith("." + domain)) return true;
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

